/* Wine closes a desktop as soon as the last program on it ends. This one never does.
 * x86_64-w64-mingw32-gcc -Os -s -nostdlib -mwindows -e start -o stay.exe stay.c -luser32 -lkernel32 */
#include <windows.h>

void start(void)
{
    MSG msg;
    GetDesktopWindow();
    PeekMessageW( &msg, NULL, 0, 0, PM_NOREMOVE );
    Sleep( INFINITE );
    ExitProcess( 0 );
}
