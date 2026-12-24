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

/* Messages between a Wine process and the app. Both ends run on the same phone, so the layout is
 * the machine's own. The Rust side of this file is native/dglink/src/lib.rs. */

#ifndef __DIRECTGAMES_LINK_H
#define __DIRECTGAMES_LINK_H

#include <stdint.h>

#define DG_LINK_VERSION 1

enum dg_kind
{
    DG_HELLO = 1,    /* version, role, pid, hwnd                          process -> app */
    DG_WELCOME = 2,  /* width, height, refresh in millihertz, for an HDR display its highest, highest
                      * average and lowest brightness (the last * 10000)  app -> process */
    /* windows */
    DG_WINDOW = 10,  /* hwnd, x, y, width, height, visible, its edges can be pulled, it has a title bar */
    DG_PIXELS = 11,  /* hwnd, width, height                    + memory file */
    DG_DAMAGE = 12,  /* hwnd, x, y, width, height */
    DG_GONE = 13,    /* hwnd */
    DG_ORDER = 14,   /* total, first, up to 13 hwnds, topmost first */
    DG_CLIENT = 15,  /* hwnd, x, y, width, height, visible, top-level hwnd */
    DG_CURSOR = 16,  /* width, height, hot x, hot y            + memory file; width 0 hides it,
                      * -1: this process' last one again */
    DG_WARP = 17,    /* x, y */
    DG_CLIP = 18,    /* on, x, y, width, height */
    DG_MODE = 19,    /* width, height of the desktop */
    DG_DESKTOP = 20, /* this process takes the input */
    DG_ALPHA = 21,   /* hwnd, whole-window alpha 0-255, pixels carry alpha */
    DG_TYPING = 22,  /* 1 = a text box was taken, 0 = left */
    DG_CLIPBOARD = 23, /* this process keeps the clipboard */
    DG_COPIED = 24,  /* bytes                                  + memory file with UTF-16 text */
    DG_WANTED = 25,  /* a program pastes the text the app has offered */
    /* input */
    DG_MOUSE = 30,   /* flags, x, y, wheel, where the shown pointer is then: x, y, visible.
                      * Answered with DG_WARP when it is somewhere else. */
    DG_KEY = 31,     /* scan code, flags */
    DG_TEXT = 32,    /* one UTF-16 unit */
    DG_CLOSE = 33,   /* ask the front window to close */
    DG_OFFER = 34,   /* Android's clipboard holds a text */
    DG_PASTE = 35,   /* bytes; the text itself                 + memory file */
    DG_MOVE = 36,    /* hwnd, x, y: put this window there */
};

enum dg_role { DG_ROLE_WINDOWS = 1, DG_ROLE_FRAMES = 2 };

struct dg_message
{
    uint32_t kind;
    int32_t  v[15];
};

#endif
