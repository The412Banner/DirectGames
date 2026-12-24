#if 0
#pragma makedep unix
#endif

/*
 * Video and sound decoding for Wine's Media Foundation, directly on FFmpeg
 *
 * Copyright 2026 The412Banner
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin St, Fifth Floor, Boston, MA 02110-1301, USA
 */

/* This is the Unix half of winegstreamer.dll. Wine's own one needs GStreamer, GLib and their plugins;
 * this one needs only FFmpeg, which Wine's file reader (winedmo) uses already. It has the "transforms":
 * decoders, and conversion of pictures and sound. For newer games winedmo reads the files; the readers
 * of older ones ("wg_parser") are in parser.c. Writing files ("wg_muxer") is answered with an error. */

#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavutil/channel_layout.h>
#include <libavutil/imgutils.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>

#include "ntstatus.h"
#define WIN32_NO_STATUS
#include "windef.h"
#include "winbase.h"
#include "initguid.h"
#include "unixlib.h"
#include "mfapi.h"
#include "mferror.h"

#define SAY(...) do { fprintf( stderr, "dgmedia: " __VA_ARGS__ ); fputc( '\n', stderr ); } while (0)

/* ---- picture formats */

struct pixels
{
    DWORD              code;   /* first part of the Windows format's GUID */
    enum AVPixelFormat format;
    BOOL               yuv;
};

static const struct pixels pixels[] =
{
    { MAKEFOURCC('N','V','1','2'), AV_PIX_FMT_NV12, TRUE },
    { MAKEFOURCC('I','4','2','0'), AV_PIX_FMT_YUV420P, TRUE },
    { MAKEFOURCC('I','Y','U','V'), AV_PIX_FMT_YUV420P, TRUE },
    { MAKEFOURCC('Y','V','1','2'), AV_PIX_FMT_YUV420P, TRUE },   /* V before U, see layout() */
    { MAKEFOURCC('Y','U','Y','2'), AV_PIX_FMT_YUYV422, TRUE },
    { MAKEFOURCC('U','Y','V','Y'), AV_PIX_FMT_UYVY422, TRUE },
    { MAKEFOURCC('Y','V','Y','U'), AV_PIX_FMT_YVYU422, TRUE },
    { MAKEFOURCC('P','0','1','0'), AV_PIX_FMT_P010LE, TRUE },
    { 20 /* D3DFMT_R8G8B8 */,      AV_PIX_FMT_BGR24 },
    { 21 /* D3DFMT_A8R8G8B8 */,    AV_PIX_FMT_BGRA },
    { 22 /* D3DFMT_X8R8G8B8 */,    AV_PIX_FMT_BGR0 },
    { 23 /* D3DFMT_R5G6B5 */,      AV_PIX_FMT_RGB565LE },
    { 24 /* D3DFMT_X1R5G5B5 */,    AV_PIX_FMT_RGB555LE },
    { 32 /* D3DFMT_A8B8G8R8 */,    AV_PIX_FMT_RGBA },
};

/* The formats DirectShow names with GUIDs of their own. */
DEFINE_GUID(SHOW_RGB555,0xe436eb7c,0x524f,0x11ce,0x9f,0x53,0x00,0x20,0xaf,0x0b,0xa7,0x70);
DEFINE_GUID(SHOW_RGB565,0xe436eb7b,0x524f,0x11ce,0x9f,0x53,0x00,0x20,0xaf,0x0b,0xa7,0x70);
DEFINE_GUID(SHOW_RGB24,0xe436eb7d,0x524f,0x11ce,0x9f,0x53,0x00,0x20,0xaf,0x0b,0xa7,0x70);
DEFINE_GUID(SHOW_RGB32,0xe436eb7e,0x524f,0x11ce,0x9f,0x53,0x00,0x20,0xaf,0x0b,0xa7,0x70);
DEFINE_GUID(SHOW_MPEG1,0xe436eb81,0x524f,0x11ce,0x9f,0x53,0x00,0x20,0xaf,0x0b,0xa7,0x70);

static DWORD format_code( const GUID *guid )
{
    if (IsEqualGUID( guid, &SHOW_RGB555 )) return 24;
    if (IsEqualGUID( guid, &SHOW_RGB565 )) return 23;
    if (IsEqualGUID( guid, &SHOW_RGB24 )) return 20;
    if (IsEqualGUID( guid, &SHOW_RGB32 )) return 22;
    if (IsEqualGUID( guid, &SHOW_MPEG1 )) return MAKEFOURCC('M','P','G','1');
    return guid->Data1;
}

static const struct pixels *find_pixels( DWORD code )
{
    unsigned int i;
    for (i = 0; i < ARRAY_SIZE(pixels); i++) if (pixels[i].code == code) return &pixels[i];
    return NULL;
}

/* One picture in the game's memory. */
struct layout
{
    const struct pixels *pixels;
    int      width, height;     /* the visible part */
    int      below;             /* lines after it, filled with the last line */
    ptrdiff_t offset[4];
    int      stride[4];
    size_t   size;
};

static int round_up( int v, int to ) { return (v + to - 1) & ~(to - 1); }

/* Windows' rules for where the lines of a picture are. stride is what the game asked for, negative
 * for pictures stored upside down, 0 for the usual one. */
static bool layout( struct layout *l, const MFVIDEOFORMAT *format, UINT align, int stride )
{
    const MFVideoInfo *info = &format->videoInfo;
    const MFVideoArea *area = &info->MinimumDisplayAperture;
    int full_w = info->dwWidth, full_h = info->dwHeight, x = 0, y = 0, line, i, planes = 1;
    bool upside_down = stride ? stride < 0 : !!(info->VideoFlags & MFVideoFlag_BottomUpLinearRep);
    DWORD code = format_code( &format->guidFormat );
    int lines[3] = {0}, row[3] = {0}, left[3] = {0};

    memset( l, 0, sizeof(*l) );
    if (!(l->pixels = find_pixels( code ))) return false;
    l->width = full_w;
    l->height = full_h;
    if (area->Area.cx > 0 && area->Area.cy > 0)
    {
        l->width = area->Area.cx;
        l->height = area->Area.cy;
        x = area->OffsetX.value;
        y = area->OffsetY.value;
    }
    if (align)
    {
        full_w = round_up( l->width, align + 1 );
        full_h = round_up( l->height, align + 1 );
        x = y = 0;
    }
    full_w = max( full_w, x + l->width );
    full_h = max( full_h, y + l->height );
    if (l->width <= 0 || l->height <= 0 || full_w > 16384 || full_h > 16384) return false;

    switch (l->pixels->format)
    {
    case AV_PIX_FMT_NV12:
        line = max( abs( stride ), round_up( full_w, 2 ) );
        full_h = round_up( full_h, 2 );
        l->stride[0] = l->stride[1] = line;
        l->offset[1] = (ptrdiff_t)line * full_h;
        l->size = l->offset[1] + (ptrdiff_t)line * (full_h / 2);
        lines[0] = full_h, lines[1] = full_h / 2, planes = 2;
        left[0] = x, left[1] = x & ~1;
        break;
    case AV_PIX_FMT_P010LE:
        line = max( abs( stride ), round_up( full_w, 2 ) * 2 );
        full_h = round_up( full_h, 2 );
        l->stride[0] = l->stride[1] = line;
        l->offset[1] = (ptrdiff_t)line * full_h;
        l->size = l->offset[1] + (ptrdiff_t)line * (full_h / 2);
        lines[0] = full_h, lines[1] = full_h / 2, planes = 2;
        left[0] = x * 2, left[1] = (x & ~1) * 2;
        break;
    case AV_PIX_FMT_YUV420P:
        line = max( abs( stride ), round_up( full_w, 2 ) );
        full_h = round_up( full_h, 2 );
        l->stride[0] = line;
        l->stride[1] = l->stride[2] = line / 2;
        i = code == MAKEFOURCC('Y','V','1','2');
        l->offset[1 + i] = (ptrdiff_t)line * full_h;
        l->offset[2 - i] = l->offset[1 + i] + (ptrdiff_t)(line / 2) * (full_h / 2);
        l->size = l->offset[2 - i] + (ptrdiff_t)(line / 2) * (full_h / 2);
        lines[0] = full_h, lines[1] = lines[2] = full_h / 2, planes = 3;
        left[0] = x, left[1] = left[2] = x / 2;
        break;
    default:
        i = av_image_get_linesize( l->pixels->format, l->pixels->yuv ? round_up( full_w, 2 ) : full_w, 0 );
        line = max( abs( stride ), round_up( i, 4 ) );
        l->stride[0] = line;
        l->size = (size_t)line * full_h;
        lines[0] = full_h;
        left[0] = av_image_get_linesize( l->pixels->format, x, 0 );
        break;
    }
    l->below = upside_down ? 0 : full_h - y - l->height;
    for (i = 0; i < planes; i++)
    {
        row[i] = i ? y / 2 : y;
        /* Upside down the first line lies at the end. */
        if (upside_down) row[i] = lines[i] - 1 - row[i];
        l->offset[i] += (ptrdiff_t)row[i] * l->stride[i] + left[i];
        if (upside_down) l->stride[i] = -l->stride[i];
    }
    return true;
}

static void planes( const struct layout *l, BYTE *data, uint8_t *out[4], int strides[4] )
{
    int i;
    for (i = 0; i < 4; i++)
    {
        out[i] = l->stride[i] ? data + l->offset[i] : NULL;
        strides[i] = l->stride[i];
    }
}

/* ---- sound formats */

struct sound
{
    enum AVSampleFormat format;
    int  rate, channels, block;
    UINT mask;
    bool packed24;
};

static WORD sound_tag( const WAVEFORMATEX *wave, UINT size )
{
    const WAVEFORMATEXTENSIBLE *ext = (const WAVEFORMATEXTENSIBLE *)wave;
    if (wave->wFormatTag == WAVE_FORMAT_EXTENSIBLE && size >= sizeof(*ext)) return ext->SubFormat.Data1;
    return wave->wFormatTag;
}

static bool find_sound( struct sound *s, const WAVEFORMATEX *wave, UINT size )
{
    WORD tag;

    memset( s, 0, sizeof(*s) );
    if (!wave || size < sizeof(PCMWAVEFORMAT) || !wave->nChannels || !wave->nSamplesPerSec) return false;
    tag = sound_tag( wave, size );
    if (tag == WAVE_FORMAT_IEEE_FLOAT) s->format = wave->wBitsPerSample == 64 ? AV_SAMPLE_FMT_DBL : AV_SAMPLE_FMT_FLT;
    else if (tag == WAVE_FORMAT_PCM) switch (wave->wBitsPerSample)
    {
    case 8: s->format = AV_SAMPLE_FMT_U8; break;
    case 16: s->format = AV_SAMPLE_FMT_S16; break;
    case 24: s->format = AV_SAMPLE_FMT_S32; s->packed24 = true; break;
    case 32: s->format = AV_SAMPLE_FMT_S32; break;
    default: return false;
    }
    else return false;
    s->rate = wave->nSamplesPerSec;
    s->channels = wave->nChannels;
    s->block = wave->nChannels * wave->wBitsPerSample / 8;
    if (wave->wFormatTag == WAVE_FORMAT_EXTENSIBLE) s->mask = ((const WAVEFORMATEXTENSIBLE *)wave)->dwChannelMask;
    return true;
}

static void channel_layout( AVChannelLayout *l, int channels, UINT mask )
{
    /* FFmpeg's numbers for loudspeakers are Windows' ones. */
    if (!mask || av_channel_layout_from_mask( l, mask ) || l->nb_channels != channels) av_channel_layout_default( l, channels );
}

/* ---- decoders */

static enum AVCodecID video_codec( DWORD code )
{
    switch (code)
    {
    case MAKEFOURCC('H','2','6','4'): case MAKEFOURCC('h','2','6','4'): case MAKEFOURCC('a','v','c','1'): case MAKEFOURCC('A','V','C','1'): return AV_CODEC_ID_H264;
    case MAKEFOURCC('H','E','V','C'): case MAKEFOURCC('H','2','6','5'): return AV_CODEC_ID_HEVC;
    case MAKEFOURCC('W','M','V','1'): return AV_CODEC_ID_WMV1;
    case MAKEFOURCC('W','M','V','2'): return AV_CODEC_ID_WMV2;
    case MAKEFOURCC('W','M','V','3'): return AV_CODEC_ID_WMV3;
    case MAKEFOURCC('W','M','V','A'): case MAKEFOURCC('W','V','C','1'): return AV_CODEC_ID_VC1;
    case MAKEFOURCC('M','P','G','1'): case MAKEFOURCC('M','P','E','G'): return AV_CODEC_ID_MPEG1VIDEO;
    case MAKEFOURCC('M','P','4','V'): case MAKEFOURCC('M','P','4','S'): return AV_CODEC_ID_MPEG4;
    case MAKEFOURCC('c','v','i','d'): case MAKEFOURCC('C','V','I','D'): return AV_CODEC_ID_CINEPAK;
    case MAKEFOURCC('I','V','5','0'): case MAKEFOURCC('i','v','5','0'): return AV_CODEC_ID_INDEO5;
    case MAKEFOURCC('V','P','8','0'): return AV_CODEC_ID_VP8;
    case MAKEFOURCC('V','P','9','0'): return AV_CODEC_ID_VP9;
    case MAKEFOURCC('A','V','0','1'): return AV_CODEC_ID_AV1;
    case MAKEFOURCC('t','h','e','o'): return AV_CODEC_ID_THEORA;
    }
    return AV_CODEC_ID_NONE;
}

static enum AVCodecID sound_codec( WORD tag )
{
    switch (tag)
    {
    case 0x0160: return AV_CODEC_ID_WMAV1;
    case 0x0161: return AV_CODEC_ID_WMAV2;
    case WAVE_FORMAT_WMAUDIO3: return AV_CODEC_ID_WMAPRO;
    case WAVE_FORMAT_WMAUDIO_LOSSLESS: return AV_CODEC_ID_WMALOSSLESS;
    case 0x000a: return AV_CODEC_ID_WMAVOICE;
    case WAVE_FORMAT_MPEGLAYER3: return AV_CODEC_ID_MP3;
    case WAVE_FORMAT_MPEG: return AV_CODEC_ID_MP2;
    case WAVE_FORMAT_MPEG_HEAAC: case WAVE_FORMAT_RAW_AAC1: case 0x1600: return AV_CODEC_ID_AAC;
    case WAVE_FORMAT_ADPCM: return AV_CODEC_ID_ADPCM_MS;
    case WAVE_FORMAT_IMA_ADPCM: return AV_CODEC_ID_ADPCM_IMA_WAV;
    case 0x0165: return AV_CODEC_ID_XMA1;
    case 0x0166: return AV_CODEC_ID_XMA2;
    }
    return AV_CODEC_ID_NONE;
}

struct item
{
    struct item *next;
    AVPacket    *packet;   /* something to decode */
    BYTE        *data;     /* a picture or sound to convert */
    UINT32       size;
    INT32        stride;
    INT64        pts, duration;
};

struct transform
{
    pthread_mutex_t          lock;
    struct wg_transform_attrs attrs;
    bool                     video, draining, sent_end, changed;

    AVCodecContext          *codec;      /* NULL: conversion only */
    AVCodecParserContext    *parser;     /* cuts a stream into pictures */
    struct item             *first, **last;
    UINT32                   queued;

    MFVIDEOFORMAT            in_video, out_video;
    WAVEFORMATEXTENSIBLE     out_wave;
    UINT32                   out_wave_size;
    struct sound             in_sound, out_sound;

    struct SwsContext       *scale;
    struct SwrContext       *resample;
    AVChannelLayout          resample_layout;
    int                      resample_rate;
    enum AVSampleFormat      resample_format;

    INT64                    last_pts, step;  /* of pictures: the time between two */
    AVFrame                 *frame;      /* decoded, not handed out yet */
    BYTE                    *sound;      /* converted sound, not handed out yet */
    UINT32                   sound_size, sound_at;
    INT64                    sound_pts;  /* AV_NOPTS_VALUE: unknown */
};

static struct transform *get( wg_transform_t t ) { return (struct transform *)(ULONG_PTR)t; }

static void drop_queue( struct transform *t )
{
    struct item *i;
    while ((i = t->first))
    {
        t->first = i->next;
        av_packet_free( &i->packet );
        free( i->data );
        free( i );
    }
    t->last = &t->first;
    t->queued = 0;
}

static void drop_output( struct transform *t )
{
    av_frame_free( &t->frame );
    free( t->sound );
    t->sound = NULL;
    t->sound_size = t->sound_at = 0;
}

static NTSTATUS wg_transform_destroy( void *args )
{
    struct transform *t = get( *(wg_transform_t *)args );
    drop_queue( t );
    drop_output( t );
    av_parser_close( t->parser );
    avcodec_free_context( &t->codec );
    sws_freeContext( t->scale );
    swr_free( &t->resample );
    av_channel_layout_uninit( &t->resample_layout );
    pthread_mutex_destroy( &t->lock );
    free( t );
    return STATUS_SUCCESS;
}

static bool set_extra( AVCodecContext *c, const void *data, UINT size )
{
    if (!size) return true;
    if (!(c->extradata = av_mallocz( size + AV_INPUT_BUFFER_PADDING_SIZE ))) return false;
    memcpy( c->extradata, data, size );
    c->extradata_size = size;
    return true;
}

static bool open_codec( struct transform *t, enum AVCodecID id )
{
    const AVCodec *codec = avcodec_find_decoder( id );

    if (!codec) { SAY( "no decoder for %s", avcodec_get_name( id ) ); return false; }
    if (!(t->codec = avcodec_alloc_context3( codec ))) return false;
    t->codec->pkt_timebase = (AVRational){ 1, 10000000 };
    return true;
}

static bool open_video( struct transform *t, const MFVIDEOFORMAT *f, UINT size )
{
    DWORD code = format_code( &f->guidFormat );
    enum AVCodecID id = video_codec( code );
    const BYTE *extra = (const BYTE *)(f + 1);
    UINT extra_size = size > sizeof(*f) ? size - sizeof(*f) : 0;

    if (id == AV_CODEC_ID_NONE) return false;
    if (id == AV_CODEC_ID_MPEG1VIDEO && size >= sizeof(struct mpeg_video_format))
    {
        const struct mpeg_video_format *m = (const struct mpeg_video_format *)f;
        extra = m->sequence_header;
        extra_size = min( m->sequence_header_count, size - (UINT)sizeof(*m) );
    }
    if (!open_codec( t, id )) return false;
    t->codec->width = t->codec->coded_width = f->videoInfo.dwWidth;
    t->codec->height = t->codec->coded_height = f->videoInfo.dwHeight;
    t->codec->codec_tag = code;
    if (!set_extra( t->codec, extra, extra_size )) return false;
    /* Games hand over H.264 and MPEG in any pieces they like, unless its lengths are written in front (avcC). */
    if ((id == AV_CODEC_ID_H264 || id == AV_CODEC_ID_HEVC) && !(extra_size && extra[0] == 1)) t->parser = av_parser_init( id );
    if (id == AV_CODEC_ID_MPEG1VIDEO) t->parser = av_parser_init( id );
    t->codec->thread_count = t->attrs.low_latency ? 1 : 4;
    t->codec->thread_type = t->attrs.low_latency ? FF_THREAD_SLICE : FF_THREAD_FRAME | FF_THREAD_SLICE;
    if (t->attrs.low_latency) t->codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
    return !avcodec_open2( t->codec, NULL, NULL );
}

static bool open_sound( struct transform *t, const WAVEFORMATEX *w, UINT size )
{
    WORD tag = sound_tag( w, size );
    enum AVCodecID id = sound_codec( tag );
    const BYTE *extra = (const BYTE *)(w + 1);
    UINT extra_size = min( w->cbSize, size > sizeof(*w) ? size - (UINT)sizeof(*w) : 0 );
    int ret;

    if (id == AV_CODEC_ID_NONE) return false;
    if (!open_codec( t, id )) return false;
    if (tag == WAVE_FORMAT_MPEG_HEAAC)
    {
        /* HEAACWAVEINFO has 12 more bytes before the decoder's own data. */
        extra += min( extra_size, 12 );
        extra_size -= min( extra_size, 12 );
    }
    if (id == AV_CODEC_ID_MP3 || id == AV_CODEC_ID_MP2) extra_size = 0;
    if (id == AV_CODEC_ID_MP3 || id == AV_CODEC_ID_MP2 || (id == AV_CODEC_ID_AAC && !extra_size)) t->parser = av_parser_init( id );
    t->codec->sample_rate = w->nSamplesPerSec;
    channel_layout( &t->codec->ch_layout, w->nChannels, w->wFormatTag == WAVE_FORMAT_EXTENSIBLE ? ((const WAVEFORMATEXTENSIBLE *)w)->dwChannelMask : 0 );
    t->codec->block_align = w->nBlockAlign;
    t->codec->bits_per_coded_sample = w->wBitsPerSample;
    t->codec->bit_rate = (int64_t)w->nAvgBytesPerSec * 8;
    t->codec->codec_tag = tag;
    if (!set_extra( t->codec, extra, extra_size )) return false;
    if ((ret = avcodec_open2( t->codec, NULL, NULL ))) SAY( "%s does not open: %s", avcodec_get_name( id ), av_err2str( ret ) );
    return !ret;
}

static NTSTATUS wg_transform_create( void *args )
{
    struct wg_transform_create_params *params = args;
    const struct wg_media_type *in = &params->input_type, *out = &params->output_type;
    struct transform *t;
    wg_transform_t handle;

    if (!in->u.format || !out->u.format || !(t = calloc( 1, sizeof(*t) ))) return STATUS_UNSUCCESSFUL;
    pthread_mutex_init( &t->lock, NULL );
    t->last = &t->first;
    t->attrs = params->attrs;
    t->sound_pts = t->last_pts = AV_NOPTS_VALUE;
    t->video = IsEqualGUID( &in->major, &MFMediaType_Video );

    if (t->video && IsEqualGUID( &out->major, &MFMediaType_Video ) && in->format_size >= sizeof(MFVIDEOFORMAT) && out->format_size >= sizeof(MFVIDEOFORMAT))
    {
        t->in_video = *in->u.video;
        t->out_video = *out->u.video;
        if (find_pixels( format_code( &t->out_video.guidFormat ) ) &&
            (find_pixels( format_code( &t->in_video.guidFormat ) ) || open_video( t, in->u.video, in->format_size ))) goto done;
        SAY( "no way from picture format %08x to %08x", (UINT)t->in_video.guidFormat.Data1, (UINT)t->out_video.guidFormat.Data1 );
    }
    else if (!t->video && IsEqualGUID( &out->major, &MFMediaType_Audio ))
    {
        t->out_wave_size = min( out->format_size, sizeof(t->out_wave) );
        memcpy( &t->out_wave, out->u.audio, t->out_wave_size );
        if (find_sound( &t->out_sound, out->u.audio, out->format_size ) &&
            (find_sound( &t->in_sound, in->u.audio, in->format_size ) || open_sound( t, in->u.audio, in->format_size ))) goto done;
        SAY( "no way from sound format %#x to %#x", in->u.audio->wFormatTag, out->u.audio->wFormatTag );
    }
    handle = (ULONG_PTR)t;
    wg_transform_destroy( &handle );
    return STATUS_UNSUCCESSFUL;

done:
    params->transform = (ULONG_PTR)t;
    return STATUS_SUCCESS;
}

static bool push_item( struct transform *t, struct item *item )
{
    if (!item) return false;
    *t->last = item;
    t->last = &item->next;
    t->queued++;
    return true;
}

static NTSTATUS wg_transform_push_data( void *args )
{
    struct wg_transform_push_data_params *params = args;
    struct transform *t = get( params->transform );
    struct wg_sample *sample = params->sample;
    INT64 pts = (sample->flags & WG_SAMPLE_FLAG_HAS_PTS) ? sample->pts : AV_NOPTS_VALUE;
    INT64 duration = (sample->flags & WG_SAMPLE_FLAG_HAS_DURATION) ? sample->duration : 0;
    const BYTE *data = (const BYTE *)(ULONG_PTR)sample->data;
    UINT32 size = sample->size;
    struct item *item;

    pthread_mutex_lock( &t->lock );
    if (t->draining || t->queued >= t->attrs.input_queue_length + 1)
    {
        params->result = MF_E_NOTACCEPTING;
        pthread_mutex_unlock( &t->lock );
        return STATUS_SUCCESS;
    }
    params->result = S_OK;
    if ((item = calloc( 1, sizeof(*item) )))
    {
        item->pts = pts;
        item->duration = duration;
        item->stride = sample->stride;
        if (t->codec)
        {
            if ((item->packet = av_packet_alloc()) && !av_new_packet( item->packet, size ))
            {
                memcpy( item->packet->data, data, size );
                item->packet->pts = item->packet->dts = pts;
                item->packet->duration = duration;
                if (sample->flags & WG_SAMPLE_FLAG_SYNC_POINT) item->packet->flags |= AV_PKT_FLAG_KEY;
            }
            else av_packet_free( &item->packet );
        }
        else
        {
            /* A two-dimensional picture fills its whole buffer. */
            item->size = sample->stride ? sample->max_size : size;
            if ((item->data = malloc( max( item->size, 1 ) ))) memcpy( item->data, data, item->size );
        }
        if (item->packet || item->data) push_item( t, item );
        else { free( item ); item = NULL; }
    }
    pthread_mutex_unlock( &t->lock );
    return item ? STATUS_SUCCESS : STATUS_NO_MEMORY;
}

static struct item *pop_item( struct transform *t )
{
    struct item *i = t->first;
    if (!i) return NULL;
    if (!(t->first = i->next)) t->last = &t->first;
    t->queued--;
    i->next = NULL;
    return i;
}

static void free_item( struct item *i )
{
    if (!i) return;
    av_packet_free( &i->packet );
    free( i->data );
    free( i );
}

/* Gives a packet to the decoder; first cut into whole pictures where that is needed. */
static void decode( struct transform *t, AVPacket *packet )
{
    int ret, used;

    if (!t->parser)
    {
        if ((ret = avcodec_send_packet( t->codec, packet )) && ret != AVERROR(EAGAIN) && ret != AVERROR_EOF)
            SAY( "%s: %s", t->codec->codec->name, av_err2str( ret ) );
        return;
    }
    {
        const uint8_t *data = packet ? packet->data : NULL;
        int size = packet ? packet->size : 0;
        int64_t pts = packet ? packet->pts : AV_NOPTS_VALUE;
        do
        {
            uint8_t *out = NULL;
            int out_size = 0;
            used = av_parser_parse2( t->parser, t->codec, &out, &out_size, data, size, pts, pts, 0 );
            if (used < 0) break;
            data += used;
            size -= used;
            pts = AV_NOPTS_VALUE;
            if (out_size)
            {
                AVPacket *p = av_packet_alloc();
                if (p && !av_new_packet( p, out_size ))
                {
                    memcpy( p->data, out, out_size );
                    p->pts = t->parser->pts;
                    p->dts = t->parser->dts;
                    /* The decoder holds several pictures by itself, so it takes these. */
                    if ((ret = avcodec_send_packet( t->codec, p )) && ret != AVERROR(EAGAIN)) SAY( "%s: %s", t->codec->codec->name, av_err2str( ret ) );
                }
                av_packet_free( &p );
            }
            else if (!packet) break;
        } while (size > 0 || (!packet && used));
        if (!packet) avcodec_send_packet( t->codec, NULL );
    }
}

/* The next decoded frame, NULL when more input is needed. */
static AVFrame *next_frame( struct transform *t )
{
    AVFrame *frame = av_frame_alloc();
    struct item *item;
    int ret;

    if (!frame) return NULL;
    for (;;)
    {
        ret = avcodec_receive_frame( t->codec, frame );
        if (!ret) return frame;
        if (ret == AVERROR_EOF)
        {
            /* All is out; the decoder is ready for a new start. */
            avcodec_flush_buffers( t->codec );
            t->draining = t->sent_end = false;
            break;
        }
        if ((item = pop_item( t )))
        {
            decode( t, item->packet );
            free_item( item );
        }
        else if (t->draining && !t->sent_end)
        {
            t->sent_end = true;
            decode( t, NULL );
        }
        else break;
    }
    av_frame_free( &frame );
    return NULL;
}

/* ---- pictures out */

static bool convert( struct transform *t, const uint8_t *const *from, const int *from_stride, enum AVPixelFormat format, int width, int height,
                     int space, bool full, const struct layout *l, BYTE *data )
{
    uint8_t *to[4];
    int to_stride[4], i, y;

    planes( l, data, to, to_stride );
    if (format == AV_PIX_FMT_YUVJ420P) { format = AV_PIX_FMT_YUV420P; full = true; }
    if (format == l->pixels->format && width == l->width && height == l->height)
        av_image_copy2( to, to_stride, (uint8_t *const *)from, from_stride, format, width, height );
    else
    {
        if (!(t->scale = sws_getCachedContext( t->scale, width, height, format, l->width, l->height, l->pixels->format,
                                               width == l->width && height == l->height ? SWS_POINT | SWS_ACCURATE_RND : SWS_BILINEAR, NULL, NULL, NULL )))
            return false;
        if (space == AVCOL_SPC_UNSPECIFIED) space = height >= 720 ? AVCOL_SPC_BT709 : AVCOL_SPC_SMPTE170M;
        sws_setColorspaceDetails( t->scale, sws_getCoefficients( space ), full, sws_getCoefficients( space ), !l->pixels->yuv, 0, 1 << 16, 1 << 16 );
        sws_scale( t->scale, from, from_stride, 0, height, to, to_stride );
    }
    /* Games may look past the last line; Windows' decoders repeat it there. */
    if (l->below > 0 && t->attrs.edge_replication != WG_TRANSFORM_EDGE_REPLICATION_NEVER) for (i = 0; i < 4 && to[i]; i++)
    {
        int lines = i ? (l->height + 1) / 2 : l->height, extra = i ? l->below / 2 : l->below;
        BYTE *last = to[i] + (ptrdiff_t)(lines - 1) * to_stride[i];
        size_t line = abs( to_stride[i] ) - (size_t)(l->offset[i] % abs( to_stride[i] ));
        for (y = 1; y <= extra; y++) memcpy( last + (ptrdiff_t)y * to_stride[i], last, line );
    }
    return true;
}

static INT64 frame_duration( const struct transform *t )
{
    const MFRatio *r = &t->out_video.videoInfo.FramesPerSecond;
    if (!r->Numerator || !r->Denominator) r = &t->in_video.videoInfo.FramesPerSecond;
    if (!r->Numerator || !r->Denominator) return 0;
    return (INT64)10000000 * r->Denominator / r->Numerator;
}

static void set_times( struct wg_sample *sample, INT64 pts, INT64 duration )
{
    sample->flags &= ~(WG_SAMPLE_FLAG_HAS_PTS | WG_SAMPLE_FLAG_HAS_DURATION);
    if (pts != AV_NOPTS_VALUE)
    {
        sample->flags |= WG_SAMPLE_FLAG_HAS_PTS | WG_SAMPLE_FLAG_PRESERVE_TIMESTAMPS;
        sample->pts = pts;
    }
    if (duration > 0)
    {
        sample->flags |= WG_SAMPLE_FLAG_HAS_DURATION;
        sample->duration = duration;
    }
}

/* Where the stream has another size than was said, the game is told once. */
static bool check_change( struct transform *t )
{
    MFVideoInfo *v = &t->out_video.videoInfo;
    int w = v->MinimumDisplayAperture.Area.cx ? v->MinimumDisplayAperture.Area.cx : v->dwWidth;
    int h = v->MinimumDisplayAperture.Area.cy ? v->MinimumDisplayAperture.Area.cy : v->dwHeight;
    UINT a = t->attrs.output_plane_align + 1;

    if (!t->attrs.allow_format_change || (t->frame->width == w && t->frame->height == h)) return false;
    memset( &v->MinimumDisplayAperture, 0, sizeof(v->MinimumDisplayAperture) );
    v->dwWidth = round_up( t->frame->width, a );
    v->dwHeight = round_up( t->frame->height, a );
    v->MinimumDisplayAperture.Area.cx = t->frame->width;
    v->MinimumDisplayAperture.Area.cy = t->frame->height;
    v->GeometricAperture = v->PanScanAperture = v->MinimumDisplayAperture;
    return true;
}

static NTSTATUS read_video( struct transform *t, struct wg_sample *sample, HRESULT *result )
{
    BYTE *data = (BYTE *)(ULONG_PTR)sample->data;
    struct item *item = NULL;
    struct layout to, from;
    bool ok;

    if (t->codec)
    {
        if (!t->frame && !(t->frame = next_frame( t ))) goto more;
        if (check_change( t )) { *result = MF_E_TRANSFORM_STREAM_CHANGE; return STATUS_SUCCESS; }
    }
    else if (!(item = pop_item( t )))
    {
        t->draining = false;
        goto more;
    }

    if (!layout( &to, &t->out_video, t->attrs.output_plane_align, sample->stride ) || to.size > sample->max_size)
    {
        SAY( "a picture of %zu bytes does not fit into %u", to.size, sample->max_size );
        free_item( item );
        return STATUS_BUFFER_TOO_SMALL;
    }
    if (item)
    {
        const uint8_t *data_in[4];
        uint8_t *in[4];
        int strides[4];
        if ((ok = layout( &from, &t->in_video, 0, item->stride ) && from.size <= item->size))
        {
            planes( &from, item->data, in, strides );
            memcpy( data_in, in, sizeof(in) );
            ok = convert( t, data_in, strides, from.pixels->format, from.width, from.height, AVCOL_SPC_UNSPECIFIED, !from.pixels->yuv, &to, data );
        }
        else SAY( "a picture to convert has %u bytes, not %zu", item->size, from.size );
        set_times( sample, item->pts, item->duration );
        sample->flags |= WG_SAMPLE_FLAG_SYNC_POINT;
        free_item( item );
    }
    else
    {
        AVFrame *f = t->frame;
        INT64 duration = frame_duration( t );
        /* Many .wmv files do not say how long a picture lasts; the decoder's own guess can be minutes. */
        if (f->best_effort_timestamp != AV_NOPTS_VALUE)
        {
            INT64 step = t->last_pts == AV_NOPTS_VALUE ? 0 : f->best_effort_timestamp - t->last_pts;
            if (step > 0 && step < 2500000) t->step = step;
            t->last_pts = f->best_effort_timestamp;
        }
        if (!duration) duration = t->step;
        ok = convert( t, (const uint8_t *const *)f->data, f->linesize, f->format, f->width, f->height, f->colorspace, f->color_range == AVCOL_RANGE_JPEG, &to, data );
        set_times( sample, f->best_effort_timestamp, duration );
        if (f->flags & AV_FRAME_FLAG_KEY) sample->flags |= WG_SAMPLE_FLAG_SYNC_POINT;
        av_frame_free( &t->frame );
    }
    if (!ok) return STATUS_UNSUCCESSFUL;
    sample->size = to.size;
    *result = S_OK;
    return STATUS_SUCCESS;

more:
    sample->size = 0;
    *result = MF_E_TRANSFORM_NEED_MORE_INPUT;
    return STATUS_SUCCESS;
}

/* ---- sound out */

/* Converts one piece of sound (none: what the converter still holds) to what the game wants. */
static bool take_sound( struct transform *t, const uint8_t **in, int count, enum AVSampleFormat format, int rate, const AVChannelLayout *from, INT64 pts )
{
    const struct sound *o = &t->out_sound;
    int width = av_get_bytes_per_sample( o->format ) * o->channels, room, got;
    uint8_t *out;

    if (from && (!t->resample || rate != t->resample_rate || format != t->resample_format || av_channel_layout_compare( from, &t->resample_layout )))
    {
        AVChannelLayout to = {0};
        int ret;
        channel_layout( &to, o->channels, o->mask );
        swr_free( &t->resample );
        ret = swr_alloc_set_opts2( &t->resample, &to, o->format, o->rate, from, format, rate, 0, NULL );
        av_channel_layout_uninit( &to );
        if (ret || swr_init( t->resample )) { swr_free( &t->resample ); return false; }
        av_channel_layout_copy( &t->resample_layout, from );
        t->resample_rate = rate;
        t->resample_format = format;
    }
    if (!t->resample) return false;
    /* What the converter holds back belongs before this piece. */
    if (pts != AV_NOPTS_VALUE) pts -= av_rescale( swr_get_delay( t->resample, 10000000 ), 1, 1 );
    room = swr_get_out_samples( t->resample, count ) + 32;
    if (!(out = malloc( (size_t)room * width ))) return false;
    got = swr_convert( t->resample, &out, room, in, count );
    if (got <= 0) { free( out ); return false; }
    if (o->packed24)
    {
        /* The upper three of four bytes. */
        int i;
        for (i = 0; i < got * o->channels; i++) memmove( out + i * 3, out + i * 4 + 1, 3 );
    }
    free( t->sound );
    t->sound = out;
    t->sound_at = 0;
    t->sound_size = got * o->block;
    t->sound_pts = pts;
    return true;
}

static bool next_sound( struct transform *t )
{
    if (t->codec)
    {
        AVFrame *f;
        while ((f = next_frame( t )))
        {
            AVChannelLayout from = {0};
            bool ok;
            if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) av_channel_layout_default( &from, f->ch_layout.nb_channels );
            else av_channel_layout_copy( &from, &f->ch_layout );
            ok = take_sound( t, (const uint8_t **)f->extended_data, f->nb_samples, f->format, f->sample_rate, &from, f->best_effort_timestamp );
            av_channel_layout_uninit( &from );
            av_frame_free( &f );
            if (ok) return true;
        }
        return false;
    }
    for (;;)
    {
        const struct sound *i = &t->in_sound;
        struct item *item = pop_item( t );
        AVChannelLayout from = {0};
        const uint8_t *in[1];
        BYTE *wide = NULL;
        int count;
        bool ok;

        if (!item)
        {
            if (!t->draining) return false;
            t->draining = false;
            ok = t->resample && take_sound( t, NULL, 0, i->format, i->rate, NULL, AV_NOPTS_VALUE );
            return ok;
        }
        count = item->size / i->block;
        in[0] = item->data;
        if (i->packed24 && (wide = calloc( max( count, 1 ), (size_t)4 * i->channels )))
        {
            int n;
            for (n = 0; n < count * i->channels; n++) memcpy( wide + n * 4 + 1, item->data + n * 3, 3 );
            in[0] = wide;
        }
        channel_layout( &from, i->channels, i->mask );
        ok = count && (!i->packed24 || wide) && take_sound( t, in, count, i->format, i->rate, &from, item->pts );
        av_channel_layout_uninit( &from );
        free( wide );
        free_item( item );
        if (ok) return true;
    }
}

static NTSTATUS read_sound( struct transform *t, struct wg_sample *sample, HRESULT *result )
{
    const struct sound *o = &t->out_sound;
    UINT32 size;

    if (!t->sound && !next_sound( t ))
    {
        sample->size = 0;
        *result = MF_E_TRANSFORM_NEED_MORE_INPUT;
        return STATUS_SUCCESS;
    }
    size = min( t->sound_size - t->sound_at, sample->max_size / o->block * o->block );
    memcpy( (BYTE *)(ULONG_PTR)sample->data, t->sound + t->sound_at, size );
    sample->size = size;
    set_times( sample, t->sound_pts, (INT64)10000000 * (size / o->block) / o->rate );
    sample->flags |= WG_SAMPLE_FLAG_SYNC_POINT;
    t->sound_at += size;
    if (t->sound_pts != AV_NOPTS_VALUE) t->sound_pts += (INT64)10000000 * (size / o->block) / o->rate;
    if (t->sound_at < t->sound_size && size) sample->flags |= WG_SAMPLE_FLAG_INCOMPLETE;
    else { free( t->sound ); t->sound = NULL; }
    *result = S_OK;
    return STATUS_SUCCESS;
}

static NTSTATUS wg_transform_read_data( void *args )
{
    struct wg_transform_read_data_params *params = args;
    struct transform *t = get( params->transform );
    NTSTATUS status;

    pthread_mutex_lock( &t->lock );
    status = t->video ? read_video( t, params->sample, &params->result ) : read_sound( t, params->sample, &params->result );
    pthread_mutex_unlock( &t->lock );
    if (status) params->sample->size = 0;
    return status;
}

/* ---- the rest */

static NTSTATUS wg_transform_get_output_type( void *args )
{
    struct wg_transform_get_output_type_params *params = args;
    struct transform *t = get( params->transform );
    const void *format = t->video ? (const void *)&t->out_video : (const void *)&t->out_wave;
    UINT32 size = t->video ? sizeof(t->out_video) : t->out_wave_size, room = params->media_type.format_size;

    params->media_type.major = t->video ? MFMediaType_Video : MFMediaType_Audio;
    params->media_type.format_size = size;
    if (room < size || !params->media_type.u.format) return STATUS_BUFFER_TOO_SMALL;
    memcpy( params->media_type.u.format, format, size );
    if (t->video) params->media_type.u.video->dwSize = size;
    return STATUS_SUCCESS;
}

static NTSTATUS wg_transform_set_output_type( void *args )
{
    struct wg_transform_set_output_type_params *params = args;
    const struct wg_media_type *type = &params->media_type;
    struct transform *t = get( params->transform );
    NTSTATUS status = STATUS_UNSUCCESSFUL;

    pthread_mutex_lock( &t->lock );
    if (t->video && type->format_size >= sizeof(MFVIDEOFORMAT) && find_pixels( format_code( &type->u.video->guidFormat ) ))
    {
        t->out_video = *type->u.video;
        status = STATUS_SUCCESS;
    }
    else if (!t->video)
    {
        struct sound s;
        if (find_sound( &s, type->u.audio, type->format_size ))
        {
            t->out_sound = s;
            t->out_wave_size = min( type->format_size, sizeof(t->out_wave) );
            memcpy( &t->out_wave, type->u.audio, t->out_wave_size );
            swr_free( &t->resample );
            free( t->sound );
            t->sound = NULL;
            status = STATUS_SUCCESS;
        }
    }
    pthread_mutex_unlock( &t->lock );
    return status;
}

static NTSTATUS wg_transform_get_status( void *args )
{
    struct wg_transform_get_status_params *params = args;
    struct transform *t = get( params->transform );
    pthread_mutex_lock( &t->lock );
    params->accepts_input = !t->draining && t->queued < t->attrs.input_queue_length + 1;
    pthread_mutex_unlock( &t->lock );
    return STATUS_SUCCESS;
}

static NTSTATUS wg_transform_drain( void *args )
{
    struct transform *t = get( *(wg_transform_t *)args );
    pthread_mutex_lock( &t->lock );
    t->draining = true;
    pthread_mutex_unlock( &t->lock );
    return STATUS_SUCCESS;
}

static NTSTATUS wg_transform_flush( void *args )
{
    struct transform *t = get( *(wg_transform_t *)args );
    pthread_mutex_lock( &t->lock );
    drop_queue( t );
    drop_output( t );
    if (t->codec) avcodec_flush_buffers( t->codec );
    if (t->parser)
    {
        enum AVCodecID id = t->codec->codec_id;
        av_parser_close( t->parser );
        t->parser = av_parser_init( id );
    }
    swr_free( &t->resample );
    t->draining = t->sent_end = false;
    pthread_mutex_unlock( &t->lock );
    return STATUS_SUCCESS;
}

static NTSTATUS wg_transform_notify_qos( void *args ) { return STATUS_SUCCESS; }

static NTSTATUS wg_transform_enable_edge_replication( void *args )
{
    struct wg_transform_enable_edge_replication_params *params = args;
    get( params->transform )->attrs.edge_replication = params->edge_replication;
    return STATUS_SUCCESS;
}

static NTSTATUS wg_init_gstreamer( void *args )
{
    av_log_set_level( AV_LOG_ERROR );
    return STATUS_SUCCESS;
}

#include "parser.c"

static NTSTATUS missing( void *args ) { return STATUS_NOT_IMPLEMENTED; }
static NTSTATUS nothing( void *args ) { return STATUS_SUCCESS; }

#define COMMON \
    [unix_wg_init_gstreamer] = wg_init_gstreamer, \
    [unix_wg_parser_create] = wg_parser_create, [unix_wg_parser_destroy] = wg_parser_destroy, [unix_wg_parser_disconnect] = wg_parser_disconnect, \
    [unix_wg_parser_get_next_read_offset] = wg_parser_get_next_read_offset, [unix_wg_parser_get_stream_count] = wg_parser_get_stream_count, \
    [unix_wg_parser_get_stream] = wg_parser_get_stream, [unix_wg_parser_stream_disable] = wg_parser_stream_disable, \
    [unix_wg_parser_stream_release_buffer] = wg_parser_stream_release_buffer, [unix_wg_parser_stream_notify_qos] = nothing, \
    [unix_wg_parser_stream_get_duration] = wg_parser_stream_get_duration, [unix_wg_parser_stream_seek] = wg_parser_stream_seek, \
    [unix_wg_transform_destroy] = wg_transform_destroy, [unix_wg_transform_get_status] = wg_transform_get_status, [unix_wg_transform_drain] = wg_transform_drain, \
    [unix_wg_transform_flush] = wg_transform_flush, [unix_wg_transform_notify_qos] = wg_transform_notify_qos, \
    [unix_wg_transform_enable_edge_replication] = wg_transform_enable_edge_replication, \
    [unix_wg_muxer_create] = missing, [unix_wg_muxer_destroy] = nothing, [unix_wg_muxer_add_stream] = missing, [unix_wg_muxer_start] = missing, \
    [unix_wg_muxer_push_sample] = missing, [unix_wg_muxer_read_data] = missing, [unix_wg_muxer_finalize] = missing

const unixlib_entry_t __wine_unix_call_funcs[] =
{
    COMMON,
    [unix_wg_transform_create] = wg_transform_create,
    [unix_wg_transform_get_output_type] = wg_transform_get_output_type,
    [unix_wg_transform_set_output_type] = wg_transform_set_output_type,
    [unix_wg_transform_push_data] = wg_transform_push_data,
    [unix_wg_transform_read_data] = wg_transform_read_data,
    [unix_wg_parser_connect] = wg_parser_connect,
    [unix_wg_parser_push_data] = wg_parser_push_data,
    [unix_wg_parser_stream_get_current_format] = wg_parser_stream_get_current_format,
    [unix_wg_parser_stream_get_codec_format] = wg_parser_stream_get_codec_format,
    [unix_wg_parser_stream_enable] = wg_parser_stream_enable,
    [unix_wg_parser_stream_get_buffer] = wg_parser_stream_get_buffer,
    [unix_wg_parser_stream_copy_buffer] = wg_parser_stream_copy_buffer,
    [unix_wg_parser_stream_get_tag] = wg_parser_stream_get_tag,
};
C_ASSERT( ARRAYSIZE(__wine_unix_call_funcs) == unix_wg_funcs_count );

/* ---- the same for 32-bit games, whose pointers are shorter */

typedef ULONG PTR32;

struct type32 { GUID major; UINT32 format_size; PTR32 format; };

static struct wg_media_type wide( const struct type32 *t )
{
    struct wg_media_type r = { .major = t->major, .format_size = t->format_size, .u.format = ULongToPtr( t->format ) };
    return r;
}

static NTSTATUS create32( void *args )
{
    struct { wg_transform_t transform; struct type32 input, output; struct wg_transform_attrs attrs; } *p = args;
    struct wg_transform_create_params params = { .input_type = wide( &p->input ), .output_type = wide( &p->output ), .attrs = p->attrs };
    NTSTATUS status = wg_transform_create( &params );
    p->transform = params.transform;
    return status;
}

static NTSTATUS get_output_type32( void *args )
{
    struct { wg_transform_t transform; struct type32 type; } *p = args;
    struct wg_transform_get_output_type_params params = { .transform = p->transform, .media_type = wide( &p->type ) };
    NTSTATUS status = wg_transform_get_output_type( &params );
    p->type.major = params.media_type.major;
    p->type.format_size = params.media_type.format_size;
    return status;
}

static NTSTATUS set_output_type32( void *args )
{
    struct { wg_transform_t transform; struct type32 type; } *p = args;
    struct wg_transform_set_output_type_params params = { .transform = p->transform, .media_type = wide( &p->type ) };
    return wg_transform_set_output_type( &params );
}

static NTSTATUS push_data32( void *args )
{
    struct { wg_transform_t transform; PTR32 sample; HRESULT result; } *p = args;
    struct wg_transform_push_data_params params = { .transform = p->transform, .sample = ULongToPtr( p->sample ) };
    NTSTATUS status = wg_transform_push_data( &params );
    p->result = params.result;
    return status;
}

static NTSTATUS read_data32( void *args )
{
    struct { wg_transform_t transform; PTR32 sample; HRESULT result; } *p = args;
    struct wg_transform_read_data_params params = { .transform = p->transform, .sample = ULongToPtr( p->sample ) };
    NTSTATUS status = wg_transform_read_data( &params );
    p->result = params.result;
    return status;
}

static NTSTATUS connect32( void *args )
{
    struct { wg_parser_t parser; PTR32 uri; UINT64 file_size; } *p = args;
    struct wg_parser_connect_params params = { .parser = p->parser, .uri = ULongToPtr( p->uri ), .file_size = p->file_size };
    return wg_parser_connect( &params );
}

static NTSTATUS parser_push32( void *args )
{
    struct { wg_parser_t parser; PTR32 data; UINT32 size; } *p = args;
    struct wg_parser_push_data_params params = { .parser = p->parser, .data = ULongToPtr( p->data ), .size = p->size };
    return wg_parser_push_data( &params );
}

struct format32 { wg_parser_stream_t stream; PTR32 format; };

static NTSTATUS current_format32( void *args )
{
    struct format32 *p = args;
    struct wg_parser_stream_get_current_format_params params = { .stream = p->stream, .format = ULongToPtr( p->format ) };
    return wg_parser_stream_get_current_format( &params );
}

static NTSTATUS codec_format32( void *args )
{
    struct format32 *p = args;
    struct wg_parser_stream_get_codec_format_params params = { .stream = p->stream, .format = ULongToPtr( p->format ) };
    return wg_parser_stream_get_codec_format( &params );
}

static NTSTATUS enable32( void *args )
{
    struct format32 *p = args;
    struct wg_parser_stream_enable_params params = { .stream = p->stream, .format = ULongToPtr( p->format ) };
    return wg_parser_stream_enable( &params );
}

static NTSTATUS get_buffer32( void *args )
{
    struct { wg_parser_t parser; wg_parser_stream_t stream; PTR32 buffer; } *p = args;
    struct wg_parser_stream_get_buffer_params params = { .parser = p->parser, .stream = p->stream, .buffer = ULongToPtr( p->buffer ) };
    return wg_parser_stream_get_buffer( &params );
}

static NTSTATUS copy_buffer32( void *args )
{
    struct { wg_parser_stream_t stream; PTR32 data; UINT32 offset, size; } *p = args;
    struct wg_parser_stream_copy_buffer_params params = { .stream = p->stream, .data = ULongToPtr( p->data ), .offset = p->offset, .size = p->size };
    return wg_parser_stream_copy_buffer( &params );
}

static NTSTATUS get_tag32( void *args )
{
    struct { wg_parser_stream_t stream; wg_parser_tag tag; PTR32 buffer, size; } *p = args;
    struct wg_parser_stream_get_tag_params params = { .stream = p->stream, .tag = p->tag, .buffer = ULongToPtr( p->buffer ), .size = ULongToPtr( p->size ) };
    return wg_parser_stream_get_tag( &params );
}

const unixlib_entry_t __wine_unix_call_wow64_funcs[] =
{
    COMMON,
    [unix_wg_transform_create] = create32,
    [unix_wg_transform_get_output_type] = get_output_type32,
    [unix_wg_transform_set_output_type] = set_output_type32,
    [unix_wg_transform_push_data] = push_data32,
    [unix_wg_transform_read_data] = read_data32,
    [unix_wg_parser_connect] = connect32,
    [unix_wg_parser_push_data] = parser_push32,
    [unix_wg_parser_stream_get_current_format] = current_format32,
    [unix_wg_parser_stream_get_codec_format] = codec_format32,
    [unix_wg_parser_stream_enable] = enable32,
    [unix_wg_parser_stream_get_buffer] = get_buffer32,
    [unix_wg_parser_stream_copy_buffer] = copy_buffer32,
    [unix_wg_parser_stream_get_tag] = get_tag32,
};
C_ASSERT( ARRAYSIZE(__wine_unix_call_wow64_funcs) == unix_wg_funcs_count );
