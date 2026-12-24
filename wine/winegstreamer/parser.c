/*
 * DirectGames video part for Wine: the readers of older games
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

/* DirectShow and the Windows Media reader give us a file piece by piece and want pictures and sound
 * back ("wg_parser"). Included by media.c, whose conversions it uses.
 *
 * Whoever asks for the next picture does the reading and decoding for it; only the bytes of the file
 * come from another thread, which Wine keeps for that. */

#include <libavformat/avformat.h>

struct parser_packet { struct parser_packet *next; AVPacket *packet; };

struct parser_stream
{
    struct parser        *parser;
    AVStream             *from;
    UINT32                number;
    bool                  enabled, eos, ended, compressed, broken;
    bool                  jump;       /* the next buffer does not follow the last one */
    AVCodecContext       *codec;
    struct parser_packet *first, **last;
    struct wg_format      native, packed, wanted;
    struct transform      t;          /* holds the converters */
    /* what the game takes next */
    BYTE                 *data;
    UINT32                size;
    INT64                 pts, duration;
    bool                  key;
    INT64                 follow;     /* where sound without a time of its own belongs */
};

struct parser
{
    pthread_mutex_t       lock;       /* everything but the reading */
    bool                  packed;     /* the game decodes by itself */
    AVFormatContext      *file;
    struct parser_stream **streams;
    UINT32                count;
    bool                  fresh;      /* nothing has been read since the file was opened */
    INT64                 start, stop; /* what the game wants to see, -1 = to the end */
    bool                  exact;

    pthread_mutex_t       io_lock;
    pthread_cond_t        asked, answered;
    bool                  connected, waiting, done;
    UINT64                size, at, offset;
    UINT32                want;
    BYTE                 *into;
    int                   got;
};

static struct parser *get_parser( wg_parser_t p ) { return (struct parser *)(ULONG_PTR)p; }
static struct parser_stream *get_stream( wg_parser_stream_t s ) { return (struct parser_stream *)(ULONG_PTR)s; }

/* ---- the file */

static int read_file( void *opaque, uint8_t *into, int size )
{
    struct parser *p = opaque;
    int got;

    if (p->size && p->at >= p->size) return AVERROR_EOF;
    pthread_mutex_lock( &p->io_lock );
    p->offset = p->at;
    p->want = size;
    p->into = into;
    p->got = AVERROR_EXIT;
    p->done = false;
    p->waiting = true;
    pthread_cond_broadcast( &p->asked );
    while (p->connected && !p->done) pthread_cond_wait( &p->answered, &p->io_lock );
    got = p->done ? p->got : AVERROR_EXIT;
    p->waiting = false;
    p->into = NULL;
    pthread_mutex_unlock( &p->io_lock );
    if (got > 0) p->at += got;
    return got ? got : AVERROR_EOF;
}

static int64_t seek_file( void *opaque, int64_t offset, int whence )
{
    struct parser *p = opaque;

    whence &= ~AVSEEK_FORCE;
    if (whence == AVSEEK_SIZE) return p->size ? (int64_t)p->size : AVERROR(ENOSYS);
    if (whence == SEEK_CUR) offset += p->at;
    else if (whence == SEEK_END) offset += p->size;
    if (offset < 0) return AVERROR(EINVAL);
    return p->at = offset;
}

static NTSTATUS wg_parser_get_next_read_offset( void *args )
{
    struct wg_parser_get_next_read_offset_params *params = args;
    struct parser *p = get_parser( params->parser );
    NTSTATUS status = VFW_E_WRONG_STATE;

    pthread_mutex_lock( &p->io_lock );
    while (p->connected && !(p->waiting && !p->done)) pthread_cond_wait( &p->asked, &p->io_lock );
    if (p->connected)
    {
        params->offset = p->offset;
        params->size = p->want;
        status = S_OK;
    }
    pthread_mutex_unlock( &p->io_lock );
    return status;
}

static NTSTATUS wg_parser_push_data( void *args )
{
    const struct wg_parser_push_data_params *params = args;
    struct parser *p = get_parser( params->parser );

    pthread_mutex_lock( &p->io_lock );
    if (p->waiting && !p->done)
    {
        p->got = params->data ? min( params->size, p->want ) : AVERROR(EIO);
        if (p->got > 0) memcpy( p->into, params->data, p->got );
        p->done = true;
        pthread_cond_broadcast( &p->answered );
    }
    pthread_mutex_unlock( &p->io_lock );
    return S_OK;
}

/* ---- what is in it */

static const DWORD picture_codes[] =
{
    [WG_VIDEO_FORMAT_BGRA] = 21, [WG_VIDEO_FORMAT_BGRx] = 22, [WG_VIDEO_FORMAT_BGR] = 20, [WG_VIDEO_FORMAT_RGB15] = 24,
    [WG_VIDEO_FORMAT_RGB16] = 23, [WG_VIDEO_FORMAT_RGBA] = 32,
    [WG_VIDEO_FORMAT_I420] = MAKEFOURCC('I','4','2','0'), [WG_VIDEO_FORMAT_NV12] = MAKEFOURCC('N','V','1','2'),
    [WG_VIDEO_FORMAT_P010_10LE] = MAKEFOURCC('P','0','1','0'), [WG_VIDEO_FORMAT_UYVY] = MAKEFOURCC('U','Y','V','Y'),
    [WG_VIDEO_FORMAT_YUY2] = MAKEFOURCC('Y','U','Y','2'), [WG_VIDEO_FORMAT_YV12] = MAKEFOURCC('Y','V','1','2'),
    [WG_VIDEO_FORMAT_YVYU] = MAKEFOURCC('Y','V','Y','U'),
};

/* Where the lines lie in a picture of Wine's older interfaces: no room around it, lines of full words. */
static bool plain_layout( struct layout *l, const struct wg_format *f )
{
    int w = f->u.video.width, h = abs( f->u.video.height ), i;
    wg_video_format v = f->u.video.format;

    memset( l, 0, sizeof(*l) );
    if (f->major_type != WG_MAJOR_TYPE_VIDEO || v >= ARRAY_SIZE(picture_codes) || !picture_codes[v]) return false;
    if (!(l->pixels = find_pixels( picture_codes[v] )) || w <= 0 || h <= 0 || w > 16384 || h > 16384) return false;
    l->width = w;
    l->height = h;
    switch (v)
    {
    case WG_VIDEO_FORMAT_I420: case WG_VIDEO_FORMAT_YV12:
        i = v == WG_VIDEO_FORMAT_YV12;
        l->stride[0] = round_up( w, 4 );
        l->stride[1] = l->stride[2] = round_up( (w + 1) / 2, 4 );
        l->offset[1 + i] = (ptrdiff_t)l->stride[0] * round_up( h, 2 );
        l->offset[2 - i] = l->offset[1 + i] + (ptrdiff_t)l->stride[1] * ((h + 1) / 2);
        l->size = l->offset[2 - i] + (ptrdiff_t)l->stride[1] * ((h + 1) / 2);
        return true;
    case WG_VIDEO_FORMAT_NV12: case WG_VIDEO_FORMAT_P010_10LE:
        l->stride[0] = l->stride[1] = round_up( v == WG_VIDEO_FORMAT_NV12 ? w : w * 2, 4 );
        l->offset[1] = (ptrdiff_t)l->stride[0] * round_up( h, 2 );
        l->size = l->offset[1] + (ptrdiff_t)l->stride[1] * ((h + 1) / 2);
        return true;
    default:
        l->stride[0] = round_up( av_image_get_linesize( l->pixels->format, l->pixels->yuv ? round_up( w, 2 ) : w, 0 ), 4 );
        l->size = (size_t)l->stride[0] * h;
        if (f->u.video.height < 0)
        {
            l->offset[0] = (ptrdiff_t)l->stride[0] * (h - 1);
            l->stride[0] = -l->stride[0];
        }
        return true;
    }
}

static void copy_extra( UINT32 *len, unsigned char *to, UINT32 room, const AVCodecParameters *c )
{
    if (c->extradata_size <= 0 || (UINT32)c->extradata_size > room) return;
    memcpy( to, c->extradata, *len = c->extradata_size );
}

/* How the stream is described to a game that gets it as it is in the file. */
static void describe_packed( struct wg_format *f, const AVStream *s )
{
    const AVCodecParameters *c = s->codecpar;

    memset( f, 0, sizeof(*f) );
    if (c->codec_type == AVMEDIA_TYPE_VIDEO)
    {
        AVRational rate = s->avg_frame_rate.num ? s->avg_frame_rate : s->r_frame_rate;
        switch (c->codec_id)
        {
        case AV_CODEC_ID_CINEPAK: f->major_type = WG_MAJOR_TYPE_VIDEO_CINEPAK; break;
        case AV_CODEC_ID_H264: f->major_type = WG_MAJOR_TYPE_VIDEO_H264; break;
        case AV_CODEC_ID_MPEG1VIDEO: f->major_type = WG_MAJOR_TYPE_VIDEO_MPEG1; break;
        case AV_CODEC_ID_INDEO5: f->major_type = WG_MAJOR_TYPE_VIDEO_INDEO; f->u.video.version = 5; break;
        case AV_CODEC_ID_WMV1: f->major_type = WG_MAJOR_TYPE_VIDEO_WMV; f->u.video.format = WG_VIDEO_FORMAT_WMV1; break;
        case AV_CODEC_ID_WMV2: f->major_type = WG_MAJOR_TYPE_VIDEO_WMV; f->u.video.format = WG_VIDEO_FORMAT_WMV2; break;
        case AV_CODEC_ID_WMV3: f->major_type = WG_MAJOR_TYPE_VIDEO_WMV; f->u.video.format = WG_VIDEO_FORMAT_WMV3; break;
        case AV_CODEC_ID_VC1:
            f->major_type = WG_MAJOR_TYPE_VIDEO_WMV;
            f->u.video.format = c->codec_tag == MAKEFOURCC('W','M','V','A') ? WG_VIDEO_FORMAT_WMVA : WG_VIDEO_FORMAT_WVC1;
            break;
        default: return;
        }
        f->u.video.width = c->width;
        f->u.video.height = c->height;
        if (rate.num > 0 && rate.den > 0) { f->u.video.fps_n = rate.num; f->u.video.fps_d = rate.den; }
        else { f->u.video.fps_n = 25; f->u.video.fps_d = 1; }
        if (c->codec_id == AV_CODEC_ID_H264) { f->u.video.profile = max( c->profile, 0 ); f->u.video.level = max( c->level, 0 ); }
        copy_extra( &f->u.video.codec_data_len, f->u.video.codec_data, sizeof(f->u.video.codec_data), c );
        return;
    }
    switch (c->codec_id)
    {
    case AV_CODEC_ID_MP1: case AV_CODEC_ID_MP2: case AV_CODEC_ID_MP3:
        f->major_type = WG_MAJOR_TYPE_AUDIO_MPEG1;
        f->u.audio.layer = c->codec_id == AV_CODEC_ID_MP1 ? 1 : c->codec_id == AV_CODEC_ID_MP2 ? 2 : 3;
        break;
    case AV_CODEC_ID_AAC: f->major_type = WG_MAJOR_TYPE_AUDIO_MPEG4; break;
    case AV_CODEC_ID_WMAV1: f->major_type = WG_MAJOR_TYPE_AUDIO_WMA; f->u.audio.version = 1; break;
    case AV_CODEC_ID_WMAV2: f->major_type = WG_MAJOR_TYPE_AUDIO_WMA; f->u.audio.version = 2; break;
    case AV_CODEC_ID_WMAPRO: f->major_type = WG_MAJOR_TYPE_AUDIO_WMA; f->u.audio.version = 3; break;
    case AV_CODEC_ID_WMALOSSLESS: f->major_type = WG_MAJOR_TYPE_AUDIO_WMA; f->u.audio.version = 4; break;
    default: return;
    }
    f->u.audio.channels = c->ch_layout.nb_channels;
    f->u.audio.rate = c->sample_rate;
    f->u.audio.bitrate = c->bit_rate;
    f->u.audio.depth = c->bits_per_coded_sample ? c->bits_per_coded_sample : 16;
    f->u.audio.block_align = c->block_align;
    copy_extra( &f->u.audio.codec_data_len, f->u.audio.codec_data, sizeof(f->u.audio.codec_data), c );
}

/* What the stream decodes to, before the game asks for something else. */
static void describe_native( struct wg_format *f, const AVStream *s )
{
    const AVCodecParameters *c = s->codecpar;

    memset( f, 0, sizeof(*f) );
    if (c->codec_type == AVMEDIA_TYPE_VIDEO)
    {
        const AVPixFmtDescriptor *d = av_pix_fmt_desc_get( c->format );
        AVRational rate = s->avg_frame_rate.num ? s->avg_frame_rate : s->r_frame_rate;
        bool rgb = d && (d->flags & (AV_PIX_FMT_FLAG_RGB | AV_PIX_FMT_FLAG_PAL));

        f->major_type = WG_MAJOR_TYPE_VIDEO;
        f->u.video.format = rgb ? WG_VIDEO_FORMAT_BGRx : WG_VIDEO_FORMAT_I420;
        f->u.video.width = c->width;
        /* Games of that time expect RGB pictures upside down. */
        f->u.video.height = rgb ? -c->height : c->height;
        if (rate.num > 0 && rate.den > 0) { f->u.video.fps_n = rate.num; f->u.video.fps_d = rate.den; }
        else { f->u.video.fps_n = 25; f->u.video.fps_d = 1; }
        return;
    }
    f->major_type = WG_MAJOR_TYPE_AUDIO;
    f->u.audio.format = WG_AUDIO_FORMAT_S16LE;
    f->u.audio.channels = c->ch_layout.nb_channels;
    f->u.audio.rate = c->sample_rate;
    if (c->ch_layout.order == AV_CHANNEL_ORDER_NATIVE) f->u.audio.channel_mask = c->ch_layout.u.mask;
    else
    {
        AVChannelLayout l = {0};
        av_channel_layout_default( &l, c->ch_layout.nb_channels );
        if (l.order == AV_CHANNEL_ORDER_NATIVE) f->u.audio.channel_mask = l.u.mask;
        av_channel_layout_uninit( &l );
    }
}

/* ---- opening and closing */

static void drop_buffer( struct parser_stream *s )
{
    free( s->data );
    s->data = NULL;
}

static void drop_packets( struct parser_stream *s )
{
    struct parser_packet *q;
    while ((q = s->first))
    {
        s->first = q->next;
        av_packet_free( &q->packet );
        free( q );
    }
    s->last = &s->first;
}

static void free_stream( struct parser_stream *s )
{
    if (!s) return;
    drop_buffer( s );
    drop_packets( s );
    avcodec_free_context( &s->codec );
    sws_freeContext( s->t.scale );
    swr_free( &s->t.resample );
    av_channel_layout_uninit( &s->t.resample_layout );
    free( s->t.sound );
    free( s );
}

static void close_file( struct parser *p )
{
    UINT32 i;

    for (i = 0; i < p->count; i++) free_stream( p->streams[i] );
    free( p->streams );
    p->streams = NULL;
    p->count = 0;
    if (p->file)
    {
        AVIOContext *io = p->file->pb;
        avformat_close_input( &p->file );
        if (io) { av_freep( &io->buffer ); avio_context_free( &io ); }
    }
}

static bool open_stream( struct parser_stream *s )
{
    const AVCodec *codec = avcodec_find_decoder( s->from->codecpar->codec_id );

    if (!codec || !(s->codec = avcodec_alloc_context3( codec ))) return false;
    if (avcodec_parameters_to_context( s->codec, s->from->codecpar ) < 0) return false;
    s->codec->pkt_timebase = (AVRational){ 1, 10000000 };
    if (codec->type == AVMEDIA_TYPE_VIDEO)
    {
        s->codec->thread_count = 4;
        s->codec->thread_type = FF_THREAD_SLICE;
    }
    return !avcodec_open2( s->codec, codec, NULL );
}

static NTSTATUS wg_parser_create( void *args )
{
    struct wg_parser_create_params *params = args;
    struct parser *p = calloc( 1, sizeof(*p) );

    if (!p) return STATUS_NO_MEMORY;
    pthread_mutex_init( &p->lock, NULL );
    pthread_mutex_init( &p->io_lock, NULL );
    pthread_cond_init( &p->asked, NULL );
    pthread_cond_init( &p->answered, NULL );
    p->packed = params->output_compressed;
    params->parser = (ULONG_PTR)p;
    return STATUS_SUCCESS;
}

static NTSTATUS wg_parser_disconnect( void *args )
{
    struct parser *p = get_parser( *(wg_parser_t *)args );

    pthread_mutex_lock( &p->io_lock );
    p->connected = false;
    pthread_cond_broadcast( &p->asked );
    pthread_cond_broadcast( &p->answered );
    pthread_mutex_unlock( &p->io_lock );
    /* Whoever was reading comes out now. */
    pthread_mutex_lock( &p->lock );
    close_file( p );
    pthread_mutex_unlock( &p->lock );
    return S_OK;
}

static NTSTATUS wg_parser_destroy( void *args )
{
    struct parser *p = get_parser( *(wg_parser_t *)args );

    if (!p) return S_OK;
    wg_parser_disconnect( args );
    pthread_cond_destroy( &p->asked );
    pthread_cond_destroy( &p->answered );
    pthread_mutex_destroy( &p->io_lock );
    pthread_mutex_destroy( &p->lock );
    free( p );
    return S_OK;
}

static NTSTATUS wg_parser_connect( void *args )
{
    const struct wg_parser_connect_params *params = args;
    struct parser *p = get_parser( params->parser );
    const int room = 128 << 10;
    AVIOContext *io = NULL;
    BYTE *buffer;
    bool packed;
    unsigned int i;
    int ret;

    pthread_mutex_lock( &p->lock );
    close_file( p );
    p->size = params->file_size == ~(UINT64)0 ? 0 : params->file_size;
    p->at = 0;
    p->start = 0;
    p->stop = -1;
    p->fresh = true;
    pthread_mutex_lock( &p->io_lock );
    p->connected = true;
    p->waiting = p->done = false;
    pthread_mutex_unlock( &p->io_lock );

    if (!(buffer = av_malloc( room )) || !(io = avio_alloc_context( buffer, room, 0, p, read_file, NULL, seek_file )) ||
        !(p->file = avformat_alloc_context()))
    {
        if (io) { av_freep( &io->buffer ); avio_context_free( &io ); } else av_free( buffer );
        goto failed;
    }
    p->file->pb = io;
    p->file->flags |= AVFMT_FLAG_CUSTOM_IO;
    if ((ret = avformat_open_input( &p->file, NULL, NULL, NULL )) < 0)
    {
        /* The context is gone, our reading part is not. */
        av_freep( &io->buffer );
        avio_context_free( &io );
        SAY( "not a file we can read: %s", av_err2str( ret ) );
        goto failed;
    }
    if ((ret = avformat_find_stream_info( p->file, NULL )) < 0) SAY( "stream information: %s", av_err2str( ret ) );

    /* Only where the next part of the game's chain decodes by itself; all else we hand over decoded. */
    packed = p->packed && (strstr( p->file->iformat->name, "asf" ) || strstr( p->file->iformat->name, "mpeg" ) || !strcmp( p->file->iformat->name, "mp3" ));
    if (!(p->streams = calloc( p->file->nb_streams, sizeof(*p->streams) ))) goto failed;
    for (i = 0; i < p->file->nb_streams; i++)
    {
        AVStream *from = p->file->streams[i];
        struct parser_stream *s;

        from->discard = AVDISCARD_ALL;
        if (from->codecpar->codec_type != AVMEDIA_TYPE_VIDEO && from->codecpar->codec_type != AVMEDIA_TYPE_AUDIO) continue;
        if (from->disposition & AV_DISPOSITION_ATTACHED_PIC) continue;
        if (from->codecpar->codec_type == AVMEDIA_TYPE_VIDEO ? from->codecpar->width <= 0 : from->codecpar->ch_layout.nb_channels <= 0) continue;
        if (!(s = calloc( 1, sizeof(*s) ))) continue;
        s->parser = p;
        s->from = from;
        s->last = &s->first;
        s->jump = true;
        s->follow = AV_NOPTS_VALUE;
        s->t.attrs.edge_replication = WG_TRANSFORM_EDGE_REPLICATION_NEVER;
        describe_packed( &s->packed, from );
        describe_native( &s->native, from );
        s->compressed = packed && s->packed.major_type != WG_MAJOR_TYPE_UNKNOWN;
        if (!s->compressed && !open_stream( s ))
        {
            SAY( "no decoder for %s", avcodec_get_name( from->codecpar->codec_id ) );
            free_stream( s );
            continue;
        }
        p->streams[p->count++] = s;
    }
    /* Wine takes the streams of a compressed Windows Media file from the back. */
    if (p->packed && strstr( p->file->iformat->name, "asf" )) for (i = 0; i < p->count / 2; i++)
    {
        struct parser_stream *s = p->streams[i];
        p->streams[i] = p->streams[p->count - 1 - i];
        p->streams[p->count - 1 - i] = s;
    }
    for (i = 0; i < p->count; i++) p->streams[i]->number = i;
    if (!p->count) { SAY( "nothing to play in this file (%s)", p->file->iformat->name ); goto failed; }
    pthread_mutex_unlock( &p->lock );
    return S_OK;

failed:
    pthread_mutex_unlock( &p->lock );
    wg_parser_disconnect( &((struct wg_parser_connect_params *)args)->parser );
    return E_FAIL;
}

static NTSTATUS wg_parser_get_stream_count( void *args )
{
    struct wg_parser_get_stream_count_params *params = args;
    params->count = get_parser( params->parser )->count;
    return S_OK;
}

static NTSTATUS wg_parser_get_stream( void *args )
{
    struct wg_parser_get_stream_params *params = args;
    struct parser *p = get_parser( params->parser );
    params->stream = params->index < p->count ? (ULONG_PTR)p->streams[params->index] : 0;
    return S_OK;
}

static NTSTATUS wg_parser_stream_get_current_format( void *args )
{
    const struct wg_parser_stream_get_current_format_params *params = args;
    const struct parser_stream *s = get_stream( params->stream );
    *params->format = s->compressed ? s->packed : s->native;
    return S_OK;
}

static NTSTATUS wg_parser_stream_get_codec_format( void *args )
{
    const struct wg_parser_stream_get_codec_format_params *params = args;
    const struct parser_stream *s = get_stream( params->stream );
    *params->format = s->packed.major_type != WG_MAJOR_TYPE_UNKNOWN ? s->packed : s->native;
    return S_OK;
}

static bool sound_format( struct sound *o, const struct wg_format *f )
{
    int bytes;

    memset( o, 0, sizeof(*o) );
    if (f->major_type != WG_MAJOR_TYPE_AUDIO || !f->u.audio.channels || !f->u.audio.rate) return false;
    switch (f->u.audio.format)
    {
    case WG_AUDIO_FORMAT_U8: o->format = AV_SAMPLE_FMT_U8; bytes = 1; break;
    case WG_AUDIO_FORMAT_S16LE: o->format = AV_SAMPLE_FMT_S16; bytes = 2; break;
    case WG_AUDIO_FORMAT_S24LE: o->format = AV_SAMPLE_FMT_S32; o->packed24 = true; bytes = 3; break;
    case WG_AUDIO_FORMAT_S32LE: o->format = AV_SAMPLE_FMT_S32; bytes = 4; break;
    case WG_AUDIO_FORMAT_F32LE: o->format = AV_SAMPLE_FMT_FLT; bytes = 4; break;
    case WG_AUDIO_FORMAT_F64LE: o->format = AV_SAMPLE_FMT_DBL; bytes = 8; break;
    default: return false;
    }
    o->rate = f->u.audio.rate;
    o->channels = f->u.audio.channels;
    o->block = bytes * o->channels;
    o->mask = f->u.audio.channel_mask;
    return true;
}

static NTSTATUS wg_parser_stream_enable( void *args )
{
    const struct wg_parser_stream_enable_params *params = args;
    struct parser_stream *s = get_stream( params->stream );
    struct layout l;

    pthread_mutex_lock( &s->parser->lock );
    s->wanted = *params->format;
    s->broken = false;
    if (!s->compressed)
    {
        swr_free( &s->t.resample );
        if (s->codec->codec_type == AVMEDIA_TYPE_AUDIO ? !sound_format( &s->t.out_sound, &s->wanted ) : !plain_layout( &l, &s->wanted ))
        {
            SAY( "stream %u: a format we do not make (%u, %u)", s->number, s->wanted.major_type, s->wanted.u.video.format );
            s->broken = true;
        }
    }
    s->from->discard = AVDISCARD_DEFAULT;
    s->enabled = true;
    pthread_mutex_unlock( &s->parser->lock );
    return S_OK;
}

static NTSTATUS wg_parser_stream_disable( void *args )
{
    struct parser_stream *s = get_stream( *(wg_parser_stream_t *)args );

    pthread_mutex_lock( &s->parser->lock );
    s->enabled = false;
    s->from->discard = AVDISCARD_ALL;
    drop_buffer( s );
    drop_packets( s );
    pthread_mutex_unlock( &s->parser->lock );
    return S_OK;
}

/* ---- pictures and sound */

/* The next packet of a stream; those of the others wait for their turn. NULL at the end. */
static AVPacket *next_packet( struct parser_stream *s )
{
    struct parser *p = s->parser;
    struct parser_packet *q;
    AVPacket *packet;
    UINT32 i;

    while (!s->first && !p->streams[0]->ended)
    {
        INT64 first = p->file->start_time == AV_NOPTS_VALUE ? 0 : av_rescale( p->file->start_time, 10000000, AV_TIME_BASE );

        if (!(packet = av_packet_alloc())) return NULL;
        p->fresh = false;
        if (av_read_frame( p->file, packet ) < 0)
        {
            av_packet_free( &packet );
            for (i = 0; i < p->count; i++) p->streams[i]->ended = true;
            break;
        }
        for (i = 0; i < p->count; i++) if (p->streams[i]->from->index == packet->stream_index) break;
        if (i == p->count || !p->streams[i]->enabled || !(q = malloc( sizeof(*q) ))) { av_packet_free( &packet ); continue; }
        av_packet_rescale_ts( packet, p->streams[i]->from->time_base, (AVRational){ 1, 10000000 } );
        if (packet->pts != AV_NOPTS_VALUE) packet->pts -= first;
        if (packet->dts != AV_NOPTS_VALUE) packet->dts -= first;
        q->packet = packet;
        q->next = NULL;
        *p->streams[i]->last = q;
        p->streams[i]->last = &q->next;
    }
    if (!(q = s->first)) return NULL;
    if (!(s->first = q->next)) s->last = &s->first;
    packet = q->packet;
    free( q );
    return packet;
}

/* Whether the game wants to see something that lies there; the end of its part ends the stream. */
static bool wanted( struct parser_stream *s, INT64 pts, INT64 duration )
{
    const struct parser *p = s->parser;
    if (pts == AV_NOPTS_VALUE) return true;
    if (p->stop >= 0 && pts >= p->stop) { s->eos = true; return false; }
    return !p->exact || pts + max( duration, 1 ) > p->start;
}

static INT64 picture_time( const struct parser_stream *s )
{
    const struct wg_format *f = &s->native;
    return f->u.video.fps_n ? (INT64)10000000 * f->u.video.fps_d / f->u.video.fps_n : 0;
}

static bool give_picture( struct parser_stream *s, const AVFrame *f )
{
    INT64 duration = f->duration > 0 && f->duration < 10000000 ? f->duration : picture_time( s );
    struct layout l;
    BYTE *data;

    if (!wanted( s, f->best_effort_timestamp, duration ) || !plain_layout( &l, &s->wanted )) return false;
    if (!(data = calloc( 1, l.size ))) return false;
    if (!convert( &s->t, (const uint8_t *const *)f->data, f->linesize, f->format, f->width, f->height, f->colorspace, f->color_range == AVCOL_RANGE_JPEG, &l, data ))
    {
        free( data );
        return false;
    }
    s->data = data;
    s->size = l.size;
    s->pts = f->best_effort_timestamp;
    s->duration = duration;
    s->key = !!(f->flags & AV_FRAME_FLAG_KEY);
    return true;
}

static bool give_sound( struct parser_stream *s, const AVFrame *f )
{
    INT64 duration = f->sample_rate ? av_rescale( f->nb_samples, 10000000, f->sample_rate ) : 0;
    /* One packet can hold many pieces of sound, and only the first one has a time. */
    INT64 pts = f->best_effort_timestamp != AV_NOPTS_VALUE ? f->best_effort_timestamp : s->follow;
    AVChannelLayout from = {0};
    bool ok;

    s->follow = pts == AV_NOPTS_VALUE ? AV_NOPTS_VALUE : pts + duration;
    if (!wanted( s, pts, duration )) return false;
    if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) av_channel_layout_default( &from, f->ch_layout.nb_channels );
    else av_channel_layout_copy( &from, &f->ch_layout );
    ok = take_sound( &s->t, (const uint8_t **)f->extended_data, f->nb_samples, f->format, f->sample_rate, &from, pts );
    av_channel_layout_uninit( &from );
    if (!ok) return false;
    s->data = s->t.sound;
    s->size = s->t.sound_size;
    s->t.sound = NULL;
    s->pts = pts;
    s->duration = av_rescale( s->size / s->t.out_sound.block, 10000000, s->t.out_sound.rate );
    s->key = true;
    return true;
}

/* Gets the next buffer of a stream ready, unless one is there already. */
static bool fill( struct parser_stream *s )
{
    AVFrame *frame = NULL;

    while (s->enabled && !s->data && !s->eos)
    {
        AVPacket *packet;
        int ret;

        if (s->compressed)
        {
            if (!(packet = next_packet( s ))) { s->eos = true; break; }
            if (wanted( s, packet->pts, packet->duration ) && packet->size && (s->data = malloc( packet->size )))
            {
                memcpy( s->data, packet->data, s->size = packet->size );
                s->pts = packet->pts;
                s->duration = packet->duration;
                s->key = !!(packet->flags & AV_PKT_FLAG_KEY);
            }
            av_packet_free( &packet );
            continue;
        }
        if (s->broken || (!frame && !(frame = av_frame_alloc()))) { s->eos = true; break; }
        if (!(ret = avcodec_receive_frame( s->codec, frame )))
        {
            if (s->codec->codec_type == AVMEDIA_TYPE_VIDEO) give_picture( s, frame );
            else give_sound( s, frame );
            av_frame_unref( frame );
            continue;
        }
        if (ret != AVERROR(EAGAIN)) { s->eos = true; break; }
        packet = next_packet( s );
        if ((ret = avcodec_send_packet( s->codec, packet )) && packet && ret != AVERROR(EAGAIN)) SAY( "%s: %s", s->codec->codec->name, av_err2str( ret ) );
        if (!packet && ret) s->eos = true;
        av_packet_free( &packet );
    }
    av_frame_free( &frame );
    return s->enabled && s->data;
}

static NTSTATUS wg_parser_stream_get_buffer( void *args )
{
    const struct wg_parser_stream_get_buffer_params *params = args;
    struct parser *p = get_parser( params->parser );
    struct wg_parser_buffer *b = params->buffer;
    struct parser_stream *s = get_stream( params->stream );
    UINT32 i;

    pthread_mutex_lock( &p->lock );
    if (s) { if (!fill( s )) s = NULL; }
    /* Without a stream the one whose turn it is. */
    else for (i = 0; i < p->count; i++)
        if (fill( p->streams[i] ) && (!s || (UINT64)p->streams[i]->pts < (UINT64)s->pts)) s = p->streams[i];
    if (!s)
    {
        pthread_mutex_unlock( &p->lock );
        return S_FALSE;
    }
    memset( b, 0, sizeof(*b) );
    if ((b->has_pts = s->pts != AV_NOPTS_VALUE)) b->pts = max( s->pts, 0 );
    if ((b->has_duration = s->duration > 0)) b->duration = s->duration;
    b->discontinuity = s->jump;
    b->delta = !s->key;
    b->size = s->size;
    b->stream = s->number;
    pthread_mutex_unlock( &p->lock );
    return S_OK;
}

static NTSTATUS wg_parser_stream_copy_buffer( void *args )
{
    const struct wg_parser_stream_copy_buffer_params *params = args;
    struct parser_stream *s = get_stream( params->stream );
    NTSTATUS status = VFW_E_WRONG_STATE;

    pthread_mutex_lock( &s->parser->lock );
    if (s->data && params->offset <= s->size && params->size <= s->size - params->offset)
    {
        memcpy( params->data, s->data + params->offset, params->size );
        status = S_OK;
    }
    pthread_mutex_unlock( &s->parser->lock );
    return status;
}

static NTSTATUS wg_parser_stream_release_buffer( void *args )
{
    struct parser_stream *s = get_stream( *(wg_parser_stream_t *)args );

    pthread_mutex_lock( &s->parser->lock );
    if (s->data) s->jump = false;
    drop_buffer( s );
    pthread_mutex_unlock( &s->parser->lock );
    return S_OK;
}

static NTSTATUS wg_parser_stream_get_duration( void *args )
{
    struct wg_parser_stream_get_duration_params *params = args;
    const struct parser_stream *s = get_stream( params->stream );
    INT64 d = s->parser->file->duration;

    params->duration = d == AV_NOPTS_VALUE || d < 0 ? 0 : av_rescale( d, 10000000, AV_TIME_BASE );
    return S_OK;
}

static NTSTATUS wg_parser_stream_get_tag( void *args )
{
    struct wg_parser_stream_get_tag_params *params = args;
    const struct parser_stream *s = get_stream( params->stream );
    const AVDictionaryEntry *e;
    UINT32 len;

    if (params->tag >= WG_PARSER_TAG_COUNT) return STATUS_INVALID_PARAMETER;
    if (!(e = av_dict_get( s->from->metadata, params->tag == WG_PARSER_TAG_LANGUAGE ? "language" : "title", NULL, 0 ))) return STATUS_NOT_FOUND;
    if ((len = strlen( e->value ) + 1) > *params->size)
    {
        *params->size = len;
        return STATUS_BUFFER_TOO_SMALL;
    }
    memcpy( params->buffer, e->value, len );
    return STATUS_SUCCESS;
}

static NTSTATUS wg_parser_stream_seek( void *args )
{
    const struct wg_parser_stream_seek_params *params = args;
    struct parser_stream *s = get_stream( params->stream );
    struct parser *p = s->parser;
    UINT32 i;
    int ret;

    pthread_mutex_lock( &p->lock );
    if ((params->stop_flags & AM_SEEKING_PositioningBitsMask) != AM_SEEKING_NoPositioning)
    {
        INT64 end = p->file->duration == AV_NOPTS_VALUE ? 0 : av_rescale( p->file->duration, 10000000, AV_TIME_BASE );
        p->stop = !params->stop_pos || (end > 0 && (INT64)params->stop_pos >= end) ? -1 : (INT64)params->stop_pos;
    }
    if ((params->start_flags & AM_SEEKING_PositioningBitsMask) != AM_SEEKING_NoPositioning)
    {
        INT64 first = p->file->start_time == AV_NOPTS_VALUE ? 0 : p->file->start_time;

        p->start = params->start_pos;
        p->exact = p->start && !(params->start_flags & AM_SEEKING_SeekToKeyFrame);
        /* A file that was just opened stands at its start. */
        if (!p->fresh || p->start)
        {
            INT64 to = first + av_rescale( p->start, AV_TIME_BASE, 10000000 );
            if ((ret = avformat_seek_file( p->file, -1, INT64_MIN, to, to, 0 )) < 0 &&
                (ret = av_seek_frame( p->file, -1, to, AVSEEK_FLAG_BACKWARD )) < 0 &&
                (p->start || (ret = av_seek_frame( p->file, -1, 0, AVSEEK_FLAG_BYTE )) < 0))
                SAY( "cannot go to %.1f s: %s", p->start / 1e7, av_err2str( ret ) );
        }
        for (i = 0; i < p->count; i++)
        {
            s = p->streams[i];
            drop_buffer( s );
            drop_packets( s );
            if (s->codec) avcodec_flush_buffers( s->codec );
            swr_free( &s->t.resample );
            s->eos = s->ended = false;
            s->follow = AV_NOPTS_VALUE;
            s->jump = true;
        }
    }
    pthread_mutex_unlock( &p->lock );
    return S_OK;
}
