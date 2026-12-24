// check DLL CACHE [DRIVER] : runs both parts without the app.
#include <cstdio>
extern "C" int dg_lsfg_prepare(const char*, const char*);
extern "C" void* dg_open_driver(const char*);
int main(int n, char** a) {
    printf("shaders: %d\n", dg_lsfg_prepare(a[1], a[2]));
    if (n > 3) printf("driver: %p\n", dg_open_driver(a[3]));
}
