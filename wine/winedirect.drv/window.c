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

#include <pthread.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <unistd.h>

#include "ntstatus.h"
#define WIN32_NO_STATUS
#include "winedirect.h"
#include "wine/debug.h"

WINE_DEFAULT_DEBUG_CHANNEL(direct);

/* Wine keeps its own desktop: it stacks, frames, moves and activates windows as Windows does.
 * We only tell the app where the top-level windows are and what they look like. */

static BOOL is_top_level( HWND hwnd )
{
    HWND desktop = NtUserGetDesktopWindow();
    return hwnd != desktop && NtUserGetAncestor( hwnd, GA_PARENT ) == desktop;
}

static BOOL is_shown( HWND hwnd )
{
    return NtUserIsWindowVisible( hwnd ) &&
           !(NtUserGetWindowLongW( NtUserGetAncestor( hwnd, GA_ROOT ), GWL_STYLE ) & WS_MINIMIZE);
}

static BOOL desktop_is( const WCHAR *wanted, ULONG size )
{
    HDESK desktop = NtUserGetThreadDesktop( GetCurrentThreadId() );
    WCHAR name[64];

    return NtUserGetObjectInformation( desktop, UOI_NAME, name, sizeof(name), NULL ) && !memcmp( name, wanted, size );
}

/* The desktop with a taskbar has a background and icons; behind a game nobody would see them. */
static BOOL is_user_desktop( HWND hwnd )
{
    static const WCHAR shellW[] = {'s','h','e','l','l',0};
    return hwnd == NtUserGetDesktopWindow() && desktop_is( shellW, sizeof(shellW) );
}

static void send_order(void)
{
    ULONG count = 256, shown = 0, i;
    HWND *list = NULL;
    NTSTATUS status;

    for (;;)
    {
        if (!(list = malloc( count * sizeof(*list) ))) return;
        status = NtUserBuildHwndList( 0, 0, FALSE, FALSE, 0, count, list, &count );
        if (!status) break;
        free( list );
        if (status != STATUS_BUFFER_TOO_SMALL) return;
    }
    for (i = 0; i < count; i++)
        if (list[i] != HWND_BOTTOM && NtUserIsWindowVisible( list[i] )) list[shown++] = list[i];
    if (shown < count && is_user_desktop( NtUserGetDesktopWindow() )) list[shown++] = NtUserGetDesktopWindow();
    for (i = 0; !i || i < shown; i += 13)
    {
        struct dg_message msg = { DG_ORDER, { shown, i } };
        ULONG j;
        for (j = 0; j < 13 && i + j < shown; j++) msg.v[2 + j] = HandleToLong( list[i + j] );
        link_send( &msg, -1 );
    }
    free( list );
}

/* Wine also keeps a hidden "Default" desktop; the game's own one is the one that is shown. */
static BOOL is_shown_desktop(void)
{
    static const WCHAR defaultW[] = {'D','e','f','a','u','l','t',0};
    return !desktop_is( defaultW, sizeof(defaultW) );
}

HDESK input_desktop;

void direct_SetDesktopWindow( HWND hwnd )
{
    struct dg_message msg = { DG_DESKTOP };
    DWORD pid;

    if (!NtUserGetWindowThread( hwnd, &pid ) || pid != GetCurrentProcessId() || !is_shown_desktop()) return;
    input_desktop = NtUserGetThreadDesktop( GetCurrentThreadId() );
    link_send( &msg, -1 );
}

BOOL direct_WindowPosChanging( HWND hwnd, UINT flags, BOOL shaped, const struct window_rects *rects )
{
    return is_top_level( hwnd ) || is_user_desktop( hwnd );
}

void direct_WindowPosChanged( HWND hwnd, HWND after, HWND owner, UINT flags,
                              const struct window_rects *rects, struct window_surface *surface )
{
    const RECT *r = &rects->visible;

    if (hwnd == NtUserGetDesktopWindow())
    {
        struct dg_message msg = { DG_MODE, { rects->window.right - rects->window.left,
                                             rects->window.bottom - rects->window.top } };
        if (msg.v[0] > 0 && msg.v[1] > 0 && is_shown_desktop()) link_send( &msg, -1 );
        if (is_user_desktop( hwnd ))
        {
            struct dg_message place = { DG_WINDOW, { HandleToLong( hwnd ), 0, 0, msg.v[0], msg.v[1], TRUE } };
            link_send( &place, -1 );
            send_order();
        }
        return;
    }
    if (is_top_level( hwnd ))
    {
        DWORD style = NtUserGetWindowLongW( hwnd, GWL_STYLE );
        struct dg_message msg = { DG_WINDOW, { HandleToLong( hwnd ), r->left, r->top, r->right - r->left,
                                               r->bottom - r->top, is_shown( hwnd ),
                                               (style & WS_THICKFRAME) && !(style & (WS_MAXIMIZE | WS_MINIMIZE)),
                                               (style & WS_CAPTION) == WS_CAPTION && !(style & (WS_MAXIMIZE | WS_MINIMIZE)) } };
        link_send( &msg, -1 );
        if (!(flags & SWP_NOZORDER) || (flags & (SWP_SHOWWINDOW | SWP_HIDEWINDOW))) send_order();
    }
}

void direct_DestroyWindow( HWND hwnd )
{
    struct dg_message msg = { DG_GONE, { HandleToLong( hwnd ) } };
    link_send( &msg, -1 );
}

static void send_alpha( HWND hwnd, BYTE alpha, BOOL per_pixel )
{
    struct dg_message msg = { DG_ALPHA, { HandleToLong( hwnd ), alpha, per_pixel } };
    link_send( &msg, -1 );
}

void direct_SetLayeredWindowAttributes( HWND hwnd, COLORREF key, BYTE alpha, DWORD flags )
{
    send_alpha( hwnd, (flags & LWA_ALPHA) ? alpha : 255, FALSE );
}

void direct_UpdateLayeredWindow( HWND hwnd, BYTE alpha, UINT flags )
{
    send_alpha( hwnd, alpha, TRUE );
}

/* TRUE: nothing of the window itself has to be drawn, its 3D picture is all there is. A window with
 * a frame keeps its own pixels, or it would have no title bar and no edges to take. */
BOOL direct_ClipClientSurfaces( HWND hwnd )
{
    DWORD style = NtUserGetWindowLongW( hwnd, GWL_STYLE );
    return (style & WS_CHILD) || !(style & (WS_CAPTION | WS_THICKFRAME));
}

/* Without a taskbar a window that was made small could never be brought back. */
LRESULT direct_SysCommand( HWND hwnd, WPARAM wparam, LPARAM lparam, const POINT *pos )
{
    static const WCHAR shellW[] = {'s','h','e','l','l',0};
    return (wparam & 0xfff0) == SC_MINIMIZE && !desktop_is( shellW, sizeof(shellW) ) ? 0 : -1;
}

/* pixels of windows drawn by the CPU */

struct direct_surface
{
    struct window_surface header;
    int                   fd;
    UINT                 *pixels;
    BOOL                  layered;
};

static void surface_set_clip( struct window_surface *surface, const RECT *rects, UINT count )
{
}

static BOOL surface_flush( struct window_surface *base, const RECT *rect, const RECT *dirty,
                           const BITMAPINFO *color, const void *bits, BOOL shape_changed,
                           const BITMAPINFO *shape_info, const void *shape )
{
    struct direct_surface *surface = (struct direct_surface *)base;
    int width = color->bmiHeader.biWidth, stride = 0, x, y;
    struct dg_message msg = { DG_DAMAGE, { HandleToLong( base->hwnd ), dirty->left, dirty->top,
                                           dirty->right - dirty->left, dirty->bottom - dirty->top } };

    if (shape) stride = shape_info->bmiHeader.biSizeImage / abs( shape_info->bmiHeader.biHeight );
    for (y = dirty->top; y < dirty->bottom; y++)
    {
        const UINT *src = (const UINT *)bits + y * width;
        const BYTE *mask = shape ? (const BYTE *)shape + y * stride : NULL;
        UINT *dst = surface->pixels + y * width;

        for (x = dirty->left; x < dirty->right; x++)
        {
            if (mask && !(mask[x / 8] & (0x80 >> (x & 7)))) dst[x] = 0;
            else dst[x] = surface->layered ? src[x] : src[x] | 0xff000000;
        }
    }
    link_send( &msg, -1 );
    return TRUE;
}

static void surface_destroy( struct window_surface *base )
{
    struct direct_surface *surface = (struct direct_surface *)base;

    munmap( surface->pixels, (size_t)4 * base->rect.right * base->rect.bottom );
    close( surface->fd );
}

static const struct window_surface_funcs surface_funcs = { surface_set_clip, surface_flush, surface_destroy };

BOOL direct_CreateWindowSurface( HWND hwnd, BOOL layered, const RECT *rect, struct window_surface **ret )
{
    int width = rect->right - rect->left, height = rect->bottom - rect->top, fd;
    struct dg_message msg = { DG_PIXELS, { HandleToLong( hwnd ), width, height } };
    BITMAPINFO info = { .bmiHeader = { sizeof(BITMAPINFOHEADER), width, -height, 1, 32, BI_RGB, width * height * 4 } };
    struct window_surface *base, *previous = *ret;
    struct direct_surface *surface;
    void *pixels;

    if (previous && previous->funcs == &surface_funcs) return TRUE;
    if (rect->left || rect->top)
    {
        FIXME( "surface of %p starts at %s\n", hwnd, wine_dbgstr_rect( rect ) );
        return TRUE;
    }
    if ((fd = memory_file( "window", (size_t)width * height * 4, &pixels )) == -1) return TRUE;
    if (!(base = window_surface_create( sizeof(*surface), &surface_funcs, hwnd, rect, &info, 0 )))
    {
        munmap( pixels, (size_t)width * height * 4 );
        close( fd );
        return TRUE;
    }
    surface = (struct direct_surface *)base;
    surface->fd = fd;
    surface->pixels = pixels;
    surface->layered = layered;
    link_send( &msg, fd );
    if (!layered) send_alpha( hwnd, 255, FALSE );
    if (previous) window_surface_release( previous );
    *ret = base;
    return TRUE;
}

/* the part of a window that a game draws with Vulkan */

/* A game whose window is as big as the screen means to fill it. With a title bar and edges its picture
 * would be squeezed between them, so they go. Not on the desktop with a taskbar, and not for a window
 * the user has maximized: that one is to be made smaller again. */
static BOOL wants_whole_screen( HWND top, RECT *screen )
{
    DWORD style = NtUserGetWindowLongW( top, GWL_STYLE );
    UINT dpi = NtUserGetDpiForWindow( top );
    RECT rect;

    if (!is_top_level( top ) || !is_shown( top ) || (style & WS_CAPTION) != WS_CAPTION ||
        (style & (WS_MAXIMIZE | WS_CHILD))) return FALSE;
    if (is_user_desktop( NtUserGetDesktopWindow() ) || !is_shown_desktop()) return FALSE;
    if (!NtUserGetWindowRect( NtUserGetDesktopWindow(), screen, dpi ) || !NtUserGetWindowRect( top, &rect, dpi )) return FALSE;
    return rect.right - rect.left >= screen->right - screen->left && rect.bottom - rect.top >= screen->bottom - screen->top;
}

LRESULT direct_WindowMessage( HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam )
{
    static const DWORD ex_edges = WS_EX_DLGMODALFRAME | WS_EX_WINDOWEDGE | WS_EX_CLIENTEDGE | WS_EX_STATICEDGE;
    static HWND last;
    static int times;
    RECT screen;

    if (msg != WM_DIRECT_WHOLE_SCREEN || !wants_whole_screen( hwnd, &screen )) return 0;
    /* A game that insists on its title bar gets it in the end. */
    if (hwnd != last) { last = hwnd; times = 0; }
    if (++times > 4) return 0;
    TRACE( "%p fills the screen without its frame\n", hwnd );
    NtUserSetWindowLong( hwnd, GWL_STYLE, NtUserGetWindowLongW( hwnd, GWL_STYLE ) & ~(WS_CAPTION | WS_THICKFRAME), FALSE );
    NtUserSetWindowLong( hwnd, GWL_EXSTYLE, NtUserGetWindowLongW( hwnd, GWL_EXSTYLE ) & ~ex_edges, FALSE );
    NtUserSetWindowPos( hwnd, 0, screen.left, screen.top, screen.right - screen.left, screen.bottom - screen.top,
                        SWP_FRAMECHANGED | SWP_NOZORDER | SWP_NOOWNERZORDER | SWP_NOACTIVATE );
    return 0;
}

/* Wine asks for this with every picture of the game. Only news goes to the app, and four times a second
 * all of it again: what a window is on, and whether it should fill the screen, takes long to find out. */
static BOOL is_news( const struct dg_message *msg )
{
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static struct { struct dg_message msg; DWORD time; } said[8];
    static UINT next;
    DWORD now = NtGetTickCount();
    BOOL ret = TRUE;
    UINT i;

    pthread_mutex_lock( &lock );
    for (i = 0; i < ARRAY_SIZE(said); i++) if (said[i].msg.v[0] == msg->v[0]) break;
    if (i == ARRAY_SIZE(said)) i = next++ % ARRAY_SIZE(said);
    else ret = now - said[i].time >= 250 || memcmp( &said[i].msg, msg, sizeof(*msg) );
    if (ret)
    {
        said[i].msg = *msg;
        said[i].time = now;
    }
    pthread_mutex_unlock( &lock );
    return ret;
}

static void game_surface_send( HWND hwnd, BOOL attached )
{
    struct dg_message msg = { DG_CLIENT, { HandleToLong( hwnd ) } };
    HWND top = NtUserGetAncestor( hwnd, GA_ROOT );
    RECT rect = {0};

    if (attached && top && NtUserGetClientRect( hwnd, &rect, NtUserGetDpiForWindow( hwnd ) ))
    {
        NtUserMapWindowPoints( hwnd, 0, (POINT *)&rect, 2, NtUserGetDpiForWindow( hwnd ) );
        msg.v[1] = rect.left;
        msg.v[2] = rect.top;
        msg.v[3] = rect.right - rect.left;
        msg.v[4] = rect.bottom - rect.top;
        msg.v[5] = is_shown( hwnd );
        msg.v[6] = HandleToLong( top );
    }
    if (!is_news( &msg )) return;
    /* Its own thread does it, when it has time for messages. */
    if (msg.v[6] && wants_whole_screen( top, &rect )) NtUserPostMessage( top, WM_DIRECT_WHOLE_SCREEN, 0, 0 );
    link_send( &msg, -1 );
}

static void game_surface_destroy( struct client_surface *surface )
{
}

static void game_surface_detach( struct client_surface *surface )
{
    game_surface_send( surface->hwnd, FALSE );
}

static void game_surface_update( struct client_surface *surface )
{
    game_surface_send( surface->hwnd, TRUE );
}

static void game_surface_present( struct client_surface *surface, HDC hdc )
{
}

static const struct client_surface_funcs game_surface_funcs =
{
    .destroy = game_surface_destroy,
    .detach = game_surface_detach,
    .update = game_surface_update,
    .present = game_surface_present,
};

struct client_surface *game_surface_create( HWND hwnd )
{
    struct client_surface *surface = client_surface_create( sizeof(*surface), &game_surface_funcs, hwnd );

    if (surface) game_surface_send( hwnd, TRUE );
    return surface;
}
