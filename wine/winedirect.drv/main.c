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
#include <unistd.h>

#include "ntstatus.h"
#define WIN32_NO_STATUS
#include "winedirect.h"
#include "edid.h"
#include "unixlib.h"
#include "wine/vulkan.h"
#include "wine/vulkan_driver.h"
#include "wine/debug.h"

WINE_DEFAULT_DEBUG_CHANNEL(direct);

/* Sizes games commonly offer. Anything larger than the screen is left out. */
static const SIZE sizes[] =
{
    { 640, 480 }, { 800, 600 }, { 1024, 768 }, { 1280, 720 }, { 1280, 800 }, { 1280, 960 }, { 1366, 768 },
    { 1600, 900 }, { 1920, 1080 }, { 1920, 1200 }, { 2560, 1440 }, { 3840, 2160 },
};

static void fill_mode( DEVMODEW *mode, UINT width, UINT height, UINT hz )
{
    memset( mode, 0, sizeof(*mode) );
    mode->dmSize = sizeof(*mode);
    mode->dmFields = DM_DISPLAYORIENTATION | DM_BITSPERPEL | DM_PELSWIDTH | DM_PELSHEIGHT |
                     DM_DISPLAYFLAGS | DM_DISPLAYFREQUENCY;
    mode->dmBitsPerPel = 32;
    mode->dmPelsWidth = width;
    mode->dmPelsHeight = height;
    mode->dmDisplayFrequency = hz;
}

static UINT direct_UpdateDisplayDevices( const struct gdi_device_manager *manager, void *param )
{
    /* Many older games start in 1024x768 and give up when the screen does not have it. The desktop keeps
     * the size the app chose; this is only the largest one games may ask for. */
    BOOL wide = welcome.v[0] >= welcome.v[1];
    UINT width = wide ? max( welcome.v[0], 1024 ) : welcome.v[0], height = wide ? max( welcome.v[1], 768 ) : welcome.v[1];
    UINT hz = (welcome.v[2] + 500) / 1000, count = 0, i;
    DEVMODEW modes[2 * ARRAY_SIZE(sizes) + 2], current;
    struct gdi_monitor monitor = {0};
    struct direct_edid_hdr hdr = { welcome.v[3], welcome.v[4], welcome.v[5] / 10000.0 };
    unsigned char edid[DIRECT_EDID_SIZE];
    struct pci_id pci = {0};
    BOOL listed = FALSE;

    manager->add_gpu( "DirectGames", &pci, NULL, param );
    manager->add_source( "direct", DISPLAY_DEVICE_ATTACHED_TO_DESKTOP | DISPLAY_DEVICE_PRIMARY_DEVICE,
                         NtUserGetSystemDpiForProcess( NULL ), param );
    SetRect( &monitor.rc_monitor, 0, 0, width, height );
    monitor.rc_work = monitor.rc_monitor;
    if (hdr.max_nits > 0)
    {
        /* Games ask how bright the display gets, and whether HDR is on in Windows. */
        monitor.edid_len = direct_edid_build( edid, &hdr, width, height, welcome.v[2] );
        monitor.edid = edid;
        monitor.hdr_enabled = TRUE;
    }
    manager->add_monitor( &monitor, param );

    for (i = 0; i < ARRAY_SIZE(sizes); i++)
    {
        if (sizes[i].cx > width || sizes[i].cy > height) continue;
        if (sizes[i].cx == width && sizes[i].cy == height) listed = TRUE;
        fill_mode( &modes[count++], sizes[i].cx, sizes[i].cy, hz );
        if (hz != 60) fill_mode( &modes[count++], sizes[i].cx, sizes[i].cy, 60 );
    }
    if (!listed)
    {
        fill_mode( &modes[count++], width, height, hz );
        if (hz != 60) fill_mode( &modes[count++], width, height, 60 );
    }
    fill_mode( &current, width, height, hz );
    current.dmFields |= DM_POSITION;
    manager->add_modes( &current, count, modes, param );
    return STATUS_SUCCESS;
}

static VkResult direct_vulkan_surface_create( HWND hwnd, BOOL raw, const struct vulkan_instance *instance,
                                              VkSurfaceKHR *surface, struct client_surface **client )
{
    /* Our Vulkan part (native/dgvk) reads the window from the otherwise unused flags. */
    VkHeadlessSurfaceCreateInfoEXT info = { .sType = VK_STRUCTURE_TYPE_HEADLESS_SURFACE_CREATE_INFO_EXT,
                                            .flags = HandleToULong( hwnd ) };
    VkResult res;

    if (!(*client = game_surface_create( hwnd ))) return VK_ERROR_OUT_OF_HOST_MEMORY;
    if ((res = instance->p_vkCreateHeadlessSurfaceEXT( instance->host.instance, &info, NULL, surface )))
    {
        client_surface_release( *client );
        *client = NULL;
    }
    return res;
}

static VkBool32 direct_presentation_support( struct vulkan_physical_device *device, uint32_t queue )
{
    return VK_TRUE;
}

static void direct_map_instance_extensions( struct vulkan_instance_extensions *ext )
{
    if (ext->has_VK_KHR_win32_surface) ext->has_VK_EXT_headless_surface = 1;
    if (ext->has_VK_EXT_headless_surface) ext->has_VK_KHR_win32_surface = 1;
}

static void direct_map_device_extensions( struct vulkan_device_extensions *ext )
{
    if (ext->has_VK_KHR_external_memory_win32) ext->has_VK_KHR_external_memory_fd = 1;
    if (ext->has_VK_KHR_external_memory_fd) ext->has_VK_KHR_external_memory_win32 = 1;
    if (ext->has_VK_KHR_external_semaphore_win32) ext->has_VK_KHR_external_semaphore_fd = 1;
    if (ext->has_VK_KHR_external_semaphore_fd) ext->has_VK_KHR_external_semaphore_win32 = 1;
    if (ext->has_VK_KHR_external_fence_win32) ext->has_VK_KHR_external_fence_fd = 1;
    if (ext->has_VK_KHR_external_fence_fd) ext->has_VK_KHR_external_fence_win32 = 1;
}

static const struct vulkan_driver_funcs vulkan_funcs =
{
    .p_vulkan_surface_create = direct_vulkan_surface_create,
    .p_get_physical_device_presentation_support = direct_presentation_support,
    .p_map_instance_extensions = direct_map_instance_extensions,
    .p_map_device_extensions = direct_map_device_extensions,
};

static UINT direct_VulkanInit( UINT version, void *handle, const struct vulkan_driver_funcs **funcs )
{
    if (version != WINE_VULKAN_DRIVER_VERSION) return STATUS_INVALID_PARAMETER;
    *funcs = &vulkan_funcs;
    return STATUS_SUCCESS;
}

static const struct user_driver_funcs funcs =
{
    .pSetCursor = direct_SetCursor,
    .pSetCursorPos = direct_SetCursorPos,
    .pClipCursor = direct_ClipCursor,
    .pSetIMECompositionRect = direct_SetIMECompositionRect,
    .pSetIMEInputActive = direct_SetIMEInputActive,
    .pClipboardWindowProc = direct_ClipboardWindowProc,
    .pUpdateDisplayDevices = direct_UpdateDisplayDevices,
    .pDestroyWindow = direct_DestroyWindow,
    .pSetDesktopWindow = direct_SetDesktopWindow,
    .pSetLayeredWindowAttributes = direct_SetLayeredWindowAttributes,
    .pUpdateLayeredWindow = direct_UpdateLayeredWindow,
    .pWindowPosChanging = direct_WindowPosChanging,
    .pCreateWindowSurface = direct_CreateWindowSurface,
    .pWindowPosChanged = direct_WindowPosChanged,
    .pWindowMessage = direct_WindowMessage,
    .pClipClientSurfaces = direct_ClipClientSurfaces,
    .pSysCommand = direct_SysCommand,
    .pVulkanInit = direct_VulkanInit,
    .pOpenGLInit = direct_OpenGLInit,
};

static NTSTATUS unix_init( void *args )
{
    if (!link_open())
    {
        ERR( "the DirectGames app does not answer\n" );
        return STATUS_UNSUCCESSFUL;
    }
    __wine_set_user_driver( &funcs, WINE_GDI_DRIVER_VERSION );
    return STATUS_SUCCESS;
}

/* Wine's own desktop always starts at 60 Hz. Games take the current rate as their limit, so it is
 * raised to what the screen can do. */
static void use_full_rate(void)
{
    UINT hz = (welcome.v[2] + 500) / 1000;
    DEVMODEW mode = { .dmSize = sizeof(mode) };

    if (hz <= 60 || !NtUserEnumDisplaySettings( NULL, ENUM_CURRENT_SETTINGS, &mode, 0 )) return;
    if (mode.dmDisplayFrequency >= hz) return;
    mode.dmDisplayFrequency = hz;
    mode.dmFields = DM_PELSWIDTH | DM_PELSHEIGHT | DM_DISPLAYFREQUENCY;
    if (NtUserChangeDisplaySettings( NULL, &mode, 0, CDS_UPDATEREGISTRY, NULL ))
        WARN( "the screen stays at 60 Hz for games\n" );
}

static NTSTATUS unix_listen( void *args )
{
    HDESK current = 0;
    struct dg_message msg;
    int fd;

    while (link_receive( &msg, &fd ))
    {
        /* A new thread starts on the hidden desktop, and Wine gives input to that one until told
         * otherwise. */
        if (input_desktop != current && NtUserSetThreadDesktop( input_desktop ))
        {
            current = input_desktop;
            NtUserSwitchDesktop( current );
            use_full_rate();
        }
        switch (msg.kind)
        {
        case DG_MOUSE: pointer_input( &msg ); break;
        case DG_KEY: key_input( &msg ); break;
        case DG_TEXT: text_input( &msg ); break;
        case DG_CLOSE: NtUserPostMessage( NtUserGetForegroundWindow(), WM_SYSCOMMAND, SC_CLOSE, 0 ); break;
        case DG_MOVE:
            NtUserSetWindowPos( LongToHandle( msg.v[0] ), 0, msg.v[1], msg.v[2], 0, 0,
                                SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_ASYNCWINDOWPOS );
            break;
        case DG_OFFER: clipboard_offer(); break;
        case DG_PASTE: clipboard_text( fd, msg.v[0] ); break;
        default: WARN( "unknown message %u\n", msg.kind ); break;
        }
        if (fd != -1) close( fd );
    }
    return STATUS_CONNECTION_DISCONNECTED;
}

const unixlib_entry_t __wine_unix_call_funcs[] = { unix_init, unix_listen };
C_ASSERT( ARRAYSIZE(__wine_unix_call_funcs) == winedirect_unix_func_count );

#ifdef _WIN64
/* Neither call has parameters, so 32-bit programs use the same ones. */
const unixlib_entry_t __wine_unix_call_wow64_funcs[] = { unix_init, unix_listen };
#endif
