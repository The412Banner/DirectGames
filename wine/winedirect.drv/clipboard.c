#if 0
#pragma makedep unix
#endif

/*
 * DirectGames display driver for Wine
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

#include "config.h"

#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <time.h>
#include <unistd.h>

#include "ntstatus.h"
#define WIN32_NO_STATUS
#include "winedirect.h"
#include "wine/debug.h"

WINE_DEFAULT_DEBUG_CHANNEL(clipboard);

/* Text only, both ways. Wine has one window for the whole desktop that looks after the clipboard,
 * and calls us in its process. Of a text in Android's clipboard we only say that it exists; it is
 * fetched when a program pastes, so Android tells the user about it only then. */

static HWND clipboard_hwnd;
static pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t arrived = PTHREAD_COND_INITIALIZER;
static BOOL offered, waiting;
static void *text;
static size_t text_size;

/* from the thread that listens to the app */

void clipboard_offer(void)
{
    pthread_mutex_lock( &mutex );
    offered = TRUE;
    pthread_mutex_unlock( &mutex );
    if (clipboard_hwnd) NtUserPostMessage( clipboard_hwnd, WM_USER, 0, 0 );
}

void clipboard_text( int fd, size_t size )
{
    void *data = NULL;

    if (fd != -1 && size >= sizeof(WCHAR) && size <= 4 << 20 && (data = malloc( size )) &&
        pread( fd, data, size, 0 ) != size)
    {
        free( data );
        data = NULL;
    }
    pthread_mutex_lock( &mutex );
    if (waiting && data)
    {
        free( text );
        text = data;
        text_size = size;
        data = NULL;
    }
    waiting = FALSE;
    pthread_cond_signal( &arrived );
    pthread_mutex_unlock( &mutex );
    free( data );
}

/* in the clipboard window's thread */

static void take_offer(void)
{
    struct set_clipboard_params params = {0};
    BOOL take;

    pthread_mutex_lock( &mutex );
    take = offered;
    offered = FALSE;
    pthread_mutex_unlock( &mutex );
    if (!take || !NtUserOpenClipboard( clipboard_hwnd, 0 )) return;
    NtUserEmptyClipboard();
    /* No data yet: Windows asks with WM_RENDERFORMAT when somebody wants it. */
    NtUserSetClipboardData( CF_UNICODETEXT, 0, &params );
    NtUserCloseClipboard();
}

static void fetch_text(void)
{
    struct dg_message msg = { DG_WANTED };
    struct set_clipboard_params params = {0};
    struct timespec until;

    clock_gettime( CLOCK_REALTIME, &until );
    until.tv_sec += 2;
    pthread_mutex_lock( &mutex );
    if (!text)
    {
        waiting = TRUE;
        link_send( &msg, -1 );
        while (waiting && !pthread_cond_timedwait( &arrived, &mutex, &until )) continue;
        waiting = FALSE;
    }
    params.data = text;
    params.size = text_size;
    text = NULL;
    pthread_mutex_unlock( &mutex );
    if (params.data) NtUserSetClipboardData( CF_UNICODETEXT, 0, &params );
    free( params.data );
}

static void send_copied(void)
{
    struct get_clipboard_params params = { .data_only = TRUE, .size = 4096 };
    struct dg_message msg = { DG_COPIED };
    void *map;
    int fd;

    if (!NtUserIsClipboardFormatAvailable( CF_UNICODETEXT ) || !NtUserOpenClipboard( clipboard_hwnd, 0 )) return;
    for (;;)
    {
        if (!(params.data = malloc( params.size ))) break;
        if (NtUserGetClipboardData( CF_UNICODETEXT, &params )) break;
        free( params.data );
        params.data = NULL;
        if (params.data_size <= params.size || params.data_size > 4 << 20) break;
        params.size = params.data_size;
        params.data_size = 0;
    }
    NtUserCloseClipboard();
    if (!params.data) return;
    if (params.size >= sizeof(WCHAR) && (fd = memory_file( "text", params.size, &map )) != -1)
    {
        memcpy( map, params.data, params.size );
        munmap( map, params.size );
        msg.v[0] = params.size;
        link_send( &msg, fd );
        close( fd );
    }
    free( params.data );
}

LRESULT direct_ClipboardWindowProc( HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam )
{
    struct dg_message ready = { DG_CLIPBOARD };

    switch (msg)
    {
    case WM_NCCREATE:
        clipboard_hwnd = hwnd;
        NtUserAddClipboardFormatListener( hwnd );
        link_send( &ready, -1 );
        return TRUE;
    case WM_USER:
        take_offer();
        return 0;
    case WM_CLIPBOARDUPDATE:
        if (NtUserGetClipboardOwner() != clipboard_hwnd) send_copied();
        break;
    case WM_RENDERFORMAT:
        if (wparam == CF_UNICODETEXT) fetch_text();
        break;
    }
    return NtUserMessageCall( hwnd, msg, wparam, lparam, NULL, NtUserDefWindowProc, FALSE );
}
