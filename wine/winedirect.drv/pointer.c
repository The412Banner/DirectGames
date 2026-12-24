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
#include <sys/mman.h>
#include <unistd.h>

#include "winedirect.h"

/* Flags of DG_MOUSE are Windows' own MOUSEEVENTF_ values, flags of DG_KEY its KEYEVENTF_ values. */

/* The app shows the pointer at once, before Windows has moved its own. Where Windows' pointer is in
 * the end counts, so the app is told when that is another place: a game may keep it in its window. */
void pointer_input( const struct dg_message *msg )
{
    static const DWORD pressed = MOUSEEVENTF_LEFTDOWN | MOUSEEVENTF_RIGHTDOWN | MOUSEEVENTF_MIDDLEDOWN |
                                 MOUSEEVENTF_XDOWN | MOUSEEVENTF_WHEEL;
    INPUT input = { .type = INPUT_MOUSE };
    POINT pos;

    if ((msg->v[0] & pressed) && !(msg->v[0] & MOUSEEVENTF_MOVE) && msg->v[6] &&
        NtUserGetCursorPos( &pos ) && (pos.x != msg->v[4] || pos.y != msg->v[5]))
    {
        /* A press goes where the user sees the pointer. */
        input.mi.dwFlags = MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE;
        input.mi.dx = msg->v[4];
        input.mi.dy = msg->v[5];
        NtUserSendHardwareInput( SEND_HWMSG_NO_RAW, 0, &input, 0 );
    }

    input.mi.dwFlags = msg->v[0];
    input.mi.dx = msg->v[1];
    input.mi.dy = msg->v[2];
    input.mi.mouseData = msg->v[3];
    NtUserSendHardwareInput( 0, 0, &input, 0 );
    if (NtUserGetCursorPos( &pos ) && (pos.x != msg->v[4] || pos.y != msg->v[5])) direct_SetCursorPos( pos.x, pos.y );
}

void key_input( const struct dg_message *msg )
{
    HKL layout = NtUserGetKeyboardLayout( 0 );
    UINT scan = msg->v[0] & 0xff;
    INPUT input = { .type = INPUT_KEYBOARD };

    input.ki.wScan = scan;
    input.ki.dwFlags = msg->v[1] & (KEYEVENTF_KEYUP | KEYEVENTF_EXTENDEDKEY);
    if (input.ki.dwFlags & KEYEVENTF_EXTENDEDKEY) scan |= 0xe000;
    input.ki.wVk = NtUserMapVirtualKeyEx( scan, MAPVK_VSC_TO_VK_EX, layout );
    NtUserSendHardwareInput( 0, 0, &input, 0 );
}

void text_input( const struct dg_message *msg )
{
    INPUT input = { .type = INPUT_KEYBOARD };

    input.ki.wScan = msg->v[0];
    input.ki.dwFlags = KEYEVENTF_UNICODE;
    NtUserSendHardwareInput( 0, 0, &input, 0 );
    input.ki.dwFlags |= KEYEVENTF_KEYUP;
    NtUserSendHardwareInput( 0, 0, &input, 0 );
}

/* A text cursor was set: somebody can type. */
BOOL direct_SetIMECompositionRect( HWND hwnd, RECT rect )
{
    static HWND last;
    static ULONG told;
    struct dg_message msg = { DG_TYPING, { TRUE } };
    ULONG now = NtGetTickCount();

    /* It comes again with every letter. */
    if (hwnd != last || now - told > 300) link_send( &msg, -1 );
    last = hwnd;
    told = now;
    return FALSE;
}

/* A text box that a game draws itself was taken or left. */
void direct_SetIMEInputActive( HWND hwnd, BOOL active )
{
    struct dg_message msg = { DG_TYPING, { active } };
    link_send( &msg, -1 );
}

BOOL direct_SetCursorPos( INT x, INT y )
{
    struct dg_message msg = { DG_WARP, { x, y } };

    link_send( &msg, -1 );
    return TRUE;
}

BOOL direct_ClipCursor( const RECT *clip, BOOL reset )
{
    struct dg_message msg = { DG_CLIP };

    if (clip && !reset)
    {
        msg.v[0] = 1;
        msg.v[1] = clip->left;
        msg.v[2] = clip->top;
        msg.v[3] = clip->right - clip->left;
        msg.v[4] = clip->bottom - clip->top;
    }
    link_send( &msg, -1 );
    return TRUE;
}

static BOOL bitmap_bits( HDC hdc, HBITMAP bitmap, int width, int height, UINT *bits )
{
    BITMAPINFO info = { .bmiHeader = { sizeof(BITMAPINFOHEADER), width, -height, 1, 32, BI_RGB, width * height * 4 } };

    return NtGdiGetDIBitsInternal( hdc, bitmap, 0, height, bits, &info, DIB_RGB_COLORS, 0, 0 );
}

static BOOL send_cursor_image( HCURSOR cursor )
{
    struct dg_message msg = { DG_CURSOR };
    UINT *mask = NULL, *pixels, i, count;
    BOOL ret = FALSE, has_alpha = FALSE;
    int width, height, fd = -1;
    void *map = NULL;
    ICONINFO info;
    BITMAP bitmap;
    HDC hdc;

    if (!NtUserGetIconInfo( cursor, &info, NULL, NULL, NULL, 0 )) return FALSE;
    hdc = NtGdiCreateCompatibleDC( 0 );
    if (!NtGdiExtGetObjectW( info.hbmMask, sizeof(bitmap), &bitmap )) goto done;
    width = bitmap.bmWidth;
    height = info.hbmColor ? bitmap.bmHeight : bitmap.bmHeight / 2;
    if (width <= 0 || height <= 0 || width > 512 || height > 512) goto done;
    count = width * height;
    /* Without colours the mask bitmap holds two pictures: "keep" on top, "flip" below. */
    if (!(mask = calloc( count, 2 * sizeof(*mask) ))) goto done;
    if ((fd = memory_file( "cursor", (size_t)count * 4, &map )) == -1) goto done;
    pixels = map;
    if (!bitmap_bits( hdc, info.hbmMask, width, info.hbmColor ? height : height * 2, mask )) goto done;
    if (info.hbmColor)
    {
        if (!bitmap_bits( hdc, info.hbmColor, width, height, pixels )) goto done;
        for (i = 0; i < count && !has_alpha; i++) has_alpha = pixels[i] >> 24 != 0;
        if (!has_alpha)
            for (i = 0; i < count; i++) pixels[i] = (mask[i] & 0xffffff) ? 0 : pixels[i] | 0xff000000;
    }
    else for (i = 0; i < count; i++)
    {
        BOOL keep = (mask[i] & 0xffffff) != 0, flip = (mask[count + i] & 0xffffff) != 0;
        /* "flip the screen below" cannot be shown; black is readable on most pictures. */
        pixels[i] = keep ? (flip ? 0xff000000 : 0) : (flip ? 0xffffffff : 0xff000000);
    }
    msg.v[0] = width;
    msg.v[1] = height;
    msg.v[2] = info.xHotspot;
    msg.v[3] = info.yHotspot;
    link_send( &msg, fd );
    ret = TRUE;

done:
    if (map) munmap( map, (size_t)width * height * 4 );
    if (fd != -1) close( fd );
    free( mask );
    NtGdiDeleteObjectApp( hdc );
    if (info.hbmColor) NtGdiDeleteObjectApp( info.hbmColor );
    NtGdiDeleteObjectApp( info.hbmMask );
    return ret;
}

void direct_SetCursor( HWND hwnd, HCURSOR cursor )
{
    static pthread_mutex_t mutex = PTHREAD_MUTEX_INITIALIZER;
    static HCURSOR last = (HCURSOR)-1;
    struct dg_message hide = { DG_CURSOR }, again = { DG_CURSOR, { -1 } };

    pthread_mutex_lock( &mutex );
    /* Another program may have had its own pointer on the screen since. */
    if (cursor == last) link_send( &again, -1 );
    else
    {
        last = cursor;
        if (!cursor || !send_cursor_image( cursor )) link_send( &hide, -1 );
    }
    pthread_mutex_unlock( &mutex );
}
