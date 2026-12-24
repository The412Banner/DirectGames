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

/* OpenGL. Wine's own code does nearly everything; the OpenGL library in use is ours
 * (wine/opengl), for which a window is just its number and its size. */

#include "config.h"

#include <stdlib.h>

#include "ntstatus.h"
#define WIN32_NO_STATUS
#include "winedirect.h"
#include "wine/debug.h"
#include "wine/opengl_driver.h"

WINE_DEFAULT_DEBUG_CHANNEL(direct);

static const struct egl_platform *egl;
static const struct opengl_funcs *funcs;

struct drawable
{
    struct opengl_drawable base;
    /* The same struct is in wine/opengl/platform_direct.c. */
    struct { UINT number; INT width, height; } window;
};

static void read_size( struct drawable *gl )
{
    HWND hwnd = gl->base.client->hwnd;
    RECT rect = {0};

    NtUserGetClientRect( hwnd, &rect, NtUserGetDpiForWindow( hwnd ) );
    gl->window.width = max( rect.right - rect.left, 1 );
    gl->window.height = max( rect.bottom - rect.top, 1 );
}

static void drawable_destroy( struct opengl_drawable *base )
{
}

static void drawable_flush( struct opengl_drawable *base, UINT flags )
{
    if (flags & GL_FLUSH_INTERVAL) funcs->p_eglSwapInterval( egl->display, abs( base->interval ) );
    if (flags & GL_FLUSH_UPDATED) read_size( CONTAINING_RECORD( base, struct drawable, base ) );
}

static BOOL drawable_swap( struct opengl_drawable *base )
{
    client_surface_present( base->client );
    return funcs->p_eglSwapBuffers( egl->display, base->surface );
}

static const struct opengl_drawable_funcs drawable_funcs =
{
    .destroy = drawable_destroy,
    .flush = drawable_flush,
    .swap = drawable_swap,
};

static BOOL direct_opengl_surface_create( HWND hwnd, BOOL raw, int format, struct opengl_drawable **ret )
{
    EGLConfig config = egl->configs[(format - 1) % egl->config_count];
    struct opengl_drawable *previous = *ret;
    struct client_surface *client;
    struct drawable *gl;

    if (previous && previous->format == format) return TRUE;
    if (!(client = game_surface_create( hwnd ))) return FALSE;
    gl = opengl_drawable_create( sizeof(*gl), &drawable_funcs, format, client );
    client_surface_release( client );
    if (!gl) return FALSE;

    /* There is no front buffer to draw into; such drawing goes to the back one. */
    gl->base.buffer_map[0] = GL_BACK_LEFT;
    gl->base.buffer_map[1] = GL_BACK_RIGHT;
    gl->base.buffer_map[GL_FRONT - GL_FRONT_LEFT] = GL_BACK;
    gl->base.buffer_map[GL_FRONT_AND_BACK - GL_FRONT_LEFT] = GL_BACK;

    gl->window.number = HandleToULong( hwnd );
    read_size( gl );
    if (!(gl->base.surface = funcs->p_eglCreateWindowSurface( egl->display, config, (void *)&gl->window, NULL )))
    {
        ERR( "no OpenGL surface for %p, error %#x\n", hwnd, funcs->p_eglGetError() );
        opengl_drawable_release( &gl->base );
        return FALSE;
    }
    if (previous) opengl_drawable_release( previous );
    *ret = &gl->base;
    return TRUE;
}

static void direct_init_egl_platform( struct egl_platform *platform )
{
    platform->type = EGL_PLATFORM_SURFACELESS_MESA;
    platform->native_display = 0;
    egl = platform;
}

UINT direct_OpenGLInit( UINT version, const struct opengl_funcs *opengl_funcs, const struct opengl_driver_funcs **driver )
{
    static struct opengl_driver_funcs direct_funcs;

    if (version != WINE_OPENGL_DRIVER_VERSION) return STATUS_INVALID_PARAMETER;
    if (!opengl_funcs->egl_handle) return STATUS_NOT_SUPPORTED;
    funcs = opengl_funcs;
    direct_funcs = **driver;
    direct_funcs.p_init_egl_platform = direct_init_egl_platform;
    direct_funcs.p_surface_create = direct_opengl_surface_create;
    *driver = &direct_funcs;
    return STATUS_SUCCESS;
}
