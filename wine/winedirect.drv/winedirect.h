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

#ifndef __WINE_WINEDIRECT_H
#define __WINE_WINEDIRECT_H

#include <pthread.h>
#include <stdarg.h>
#include <stddef.h>

#include "windef.h"
#include "winbase.h"
#include "wingdi.h"
#include "winuser.h"
#include "ntuser.h"
#include "ntgdi.h"
#include "wine/gdi_driver.h"
#include "link.h"

extern struct dg_message welcome;

/* link.c */
extern BOOL link_open(void);
extern void link_send( const struct dg_message *msg, int fd );
/* The caller closes the file that may come with it (-1 = none). */
extern BOOL link_receive( struct dg_message *msg, int *fd );
extern int memory_file( const char *name, size_t size, void **map );

/* window.c */
/* The desktop the player sees, once this process owns it. */
extern HDESK input_desktop;
extern void direct_SetDesktopWindow( HWND hwnd );
extern BOOL direct_WindowPosChanging( HWND hwnd, UINT flags, BOOL shaped, const struct window_rects *rects );
/* Our own message to a window of a game. */
#define WM_DIRECT_WHOLE_SCREEN WM_WINE_FIRST_DRIVER_MSG
extern LRESULT direct_WindowMessage( HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam );
extern void direct_WindowPosChanged( HWND hwnd, HWND after, HWND owner, UINT flags,
                                     const struct window_rects *rects, struct window_surface *surface );
extern BOOL direct_CreateWindowSurface( HWND hwnd, BOOL layered, const RECT *rect, struct window_surface **surface );
extern void direct_DestroyWindow( HWND hwnd );
extern void direct_UpdateLayeredWindow( HWND hwnd, BYTE alpha, UINT flags );
extern void direct_SetLayeredWindowAttributes( HWND hwnd, COLORREF key, BYTE alpha, DWORD flags );
extern BOOL direct_ClipClientSurfaces( HWND hwnd );
extern LRESULT direct_SysCommand( HWND hwnd, WPARAM wparam, LPARAM lparam, const POINT *pos );
extern struct client_surface *game_surface_create( HWND hwnd );

/* opengl.c */
struct opengl_funcs;
struct opengl_driver_funcs;
extern UINT direct_OpenGLInit( UINT version, const struct opengl_funcs *funcs, const struct opengl_driver_funcs **driver );

/* pointer.c */
extern void direct_SetCursor( HWND hwnd, HCURSOR cursor );
extern BOOL direct_SetCursorPos( INT x, INT y );
extern BOOL direct_ClipCursor( const RECT *clip, BOOL reset );
extern void pointer_input( const struct dg_message *msg );
extern void key_input( const struct dg_message *msg );
extern void text_input( const struct dg_message *msg );
extern BOOL direct_SetIMECompositionRect( HWND hwnd, RECT rect );
extern void direct_SetIMEInputActive( HWND hwnd, BOOL active );

/* clipboard.c */
extern LRESULT direct_ClipboardWindowProc( HWND hwnd, UINT msg, WPARAM wparam, LPARAM lparam );
extern void clipboard_offer(void);
extern void clipboard_text( int fd, size_t size );

#endif
