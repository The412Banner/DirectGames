/* XInput for DirectGames: reads the controllers from a page the app keeps up to date
 * (app: play/Pads.kt). One file serves every XInput version. */

#include <windows.h>

typedef struct { WORD buttons; BYTE lt, rt; SHORT lx, ly, rx, ry; } GAMEPAD;
typedef struct { DWORD packet; GAMEPAD pad; } STATE;
typedef struct { WORD left, right; } VIBRATION;
typedef struct { BYTE type, sub; WORD flags; GAMEPAD pad; VIBRATION vibration; } CAPABILITIES;
typedef struct { BYTE type, level; } BATTERY;
typedef struct { WORD key; WCHAR unicode; WORD flags; BYTE user, hid; } KEYSTROKE;

typedef volatile struct
{
    DWORD connected, packet;
    GAMEPAD pad;
    DWORD rumble;
    BYTE spare[40];
} PLACE;

static PLACE *places;
static LONG enabled = 1;

static PLACE *place( DWORD user )
{
    static LONG tried;
    if (!places && !InterlockedExchange( &tried, 1 ))
    {
        WCHAR name[1024];
        HANDLE file, map;
        if (GetEnvironmentVariableW( L"DG_PADS", name, 1024 ) - 1 < 1023 &&
            (file = CreateFileW( name, GENERIC_READ | GENERIC_WRITE, 7, NULL, OPEN_EXISTING, 0, NULL )) != INVALID_HANDLE_VALUE)
        {
            if ((map = CreateFileMappingW( file, NULL, PAGE_READWRITE, 0, 256, NULL )))
            {
                places = MapViewOfFile( map, FILE_MAP_READ | FILE_MAP_WRITE, 0, 0, 256 );
                CloseHandle( map );
            }
            CloseHandle( file );
        }
    }
    return places && user < 4 && places[user].connected ? &places[user] : NULL;
}

static DWORD get_state( DWORD user, STATE *state, WORD mask )
{
    PLACE *p = place( user );
    if (user >= 4 || !state) return ERROR_BAD_ARGUMENTS;
    if (!p) return ERROR_DEVICE_NOT_CONNECTED;
    memset( state, 0, sizeof(*state) );
    state->packet = p->packet;
    if (enabled) state->pad = *(GAMEPAD *)&p->pad;
    state->pad.buttons &= mask;
    return ERROR_SUCCESS;
}

DWORD WINAPI XInputGetState( DWORD user, STATE *state ) { return get_state( user, state, 0xf3ff ); }
DWORD WINAPI XInputGetStateEx( DWORD user, STATE *state ) { return get_state( user, state, 0xffff ); }

DWORD WINAPI XInputSetState( DWORD user, VIBRATION *v )
{
    PLACE *p = place( user );
    if (user >= 4 || !v) return ERROR_BAD_ARGUMENTS;
    if (!p) return ERROR_DEVICE_NOT_CONNECTED;
    p->rumble = enabled ? v->left | (DWORD)v->right << 16 : 0;
    return ERROR_SUCCESS;
}

DWORD WINAPI XInputGetCapabilities( DWORD user, DWORD flags, CAPABILITIES *c )
{
    if (user >= 4 || !c) return ERROR_BAD_ARGUMENTS;
    if (!place( user )) return ERROR_DEVICE_NOT_CONNECTED;
    memset( c, 0, sizeof(*c) );
    c->type = c->sub = 1;
    c->flags = 1; /* rumble */
    c->pad.buttons = 0xf3ff;
    c->pad.lt = c->pad.rt = 0xff;
    c->pad.lx = c->pad.ly = c->pad.rx = c->pad.ry = (SHORT)0xffc0;
    c->vibration.left = c->vibration.right = 0xffff;
    return ERROR_SUCCESS;
}

void WINAPI XInputEnable( BOOL on )
{
    int i;
    enabled = on;
    if (!on && places) for (i = 0; i < 4; i++) places[i].rumble = 0;
}

DWORD WINAPI XInputGetBatteryInformation( DWORD user, BYTE type, BATTERY *b )
{
    if (user >= 4 || !b) return ERROR_BAD_ARGUMENTS;
    if (!place( user )) return ERROR_DEVICE_NOT_CONNECTED;
    b->type = type ? 0 : 1; /* no headset; the pad counts as wired */
    b->level = type ? 0 : 3;
    return ERROR_SUCCESS;
}

DWORD WINAPI XInputGetKeystroke( DWORD user, DWORD reserved, KEYSTROKE *k ) { return place( user == 255 ? 0 : user ) ? ERROR_EMPTY : ERROR_DEVICE_NOT_CONNECTED; }

DWORD WINAPI XInputGetDSoundAudioDeviceGuids( DWORD user, GUID *render, GUID *capture )
{
    if (!place( user )) return ERROR_DEVICE_NOT_CONNECTED;
    memset( render, 0, sizeof(*render) );
    memset( capture, 0, sizeof(*capture) );
    return ERROR_SUCCESS;
}

DWORD WINAPI XInputGetAudioDeviceIds( DWORD user, WCHAR *render, UINT *n, WCHAR *capture, UINT *m )
{
    if (!place( user )) return ERROR_DEVICE_NOT_CONNECTED;
    if (n) *n = 0;
    if (m) *m = 0;
    return ERROR_SUCCESS;
}

BOOL WINAPI DllMain( HINSTANCE i, DWORD reason, void *r )
{
    if (reason == DLL_PROCESS_ATTACH) DisableThreadLibraryCalls( i );
    return TRUE;
}
