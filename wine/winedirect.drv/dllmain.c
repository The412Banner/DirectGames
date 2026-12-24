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

#include <stdarg.h>
#include "windef.h"
#include "winbase.h"
#include "winternl.h"
#include "unixlib.h"

static DWORD WINAPI listen_thread( void *arg )
{
    WCHAR hdr[4];

    /* DXVK 2.4 reads the display's brightness with this library, but does not load it itself. */
    if (GetEnvironmentVariableW( L"DXVK_HDR", hdr, ARRAY_SIZE(hdr) ) == 1 && hdr[0] == '1') LoadLibraryW( L"setupapi.dll" );
    /* Returns only when the app has gone away. */
    WINE_UNIX_CALL( winedirect_unix_listen, NULL );
    TerminateProcess( GetCurrentProcess(), 1 );
    return 0;
}

BOOL WINAPI DllMain( HINSTANCE instance, DWORD reason, void *reserved )
{
    if (reason != DLL_PROCESS_ATTACH) return TRUE;
    DisableThreadLibraryCalls( instance );
    if (__wine_init_unix_call()) return FALSE;
    if (WINE_UNIX_CALL( winedirect_unix_init, NULL )) return FALSE;
    CloseHandle( CreateThread( NULL, 0, listen_thread, NULL, 0, NULL ) );
    return TRUE;
}
