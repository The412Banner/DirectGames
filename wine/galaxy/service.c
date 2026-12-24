// "GalaxyCommunication": games look for GOG Galaxy's Windows service and wake it before they talk to
// port 9977. The answers come from the app (native/comet); this only is there and runs, as comet's
// dummy service does.
// x86_64-w64-mingw32-gcc -Os -s -nostdlib -ffreestanding -Wl,--entry=start,--subsystem,windows -o ../../app/src/main/res/raw/galaxy_communication.exe service.c -ladvapi32 -lkernel32
#include <windows.h>

static wchar_t name[] = L"GalaxyCommunication";
static SERVICE_STATUS_HANDLE handle;
static HANDLE over;

static void tell(DWORD state) {
    SERVICE_STATUS s = {0};
    s.dwServiceType = SERVICE_WIN32_OWN_PROCESS;
    s.dwCurrentState = state;
    s.dwControlsAccepted = state == SERVICE_RUNNING ? SERVICE_ACCEPT_STOP | SERVICE_ACCEPT_SHUTDOWN : 0;
    SetServiceStatus(handle, &s);
}

static void WINAPI control(DWORD what) {
    if (what == SERVICE_CONTROL_STOP || what == SERVICE_CONTROL_SHUTDOWN) { tell(SERVICE_STOP_PENDING); SetEvent(over); }
}

static void WINAPI run(DWORD count, wchar_t **arguments) {
    if (!(handle = RegisterServiceCtrlHandlerW(name, control))) return;
    over = CreateEventW(NULL, TRUE, FALSE, NULL);
    tell(SERVICE_RUNNING);
    WaitForSingleObject(over, INFINITE);
    tell(SERVICE_STOPPED);
}

void start(void) {
    SERVICE_TABLE_ENTRYW table[] = {{name, run}, {NULL, NULL}};
    ExitProcess(StartServiceCtrlDispatcherW(table) ? 0 : GetLastError());
}
