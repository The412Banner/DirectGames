// Compiles every line of stdin with Android's own pattern library, which refuses things a PC's Java accepts.
#include <dlfcn.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>
int main(void) {
    char line[4096]; int bad = 0, n = 0;
    void *(*open)(const char *, unsigned, void *, int *) = 0;
    void *lib = dlopen("/apex/com.android.i18n/lib64/libicui18n.so", RTLD_NOW);
    // The version is part of the function's name.
    for (int v = 60; lib && !open && v < 120; v++) { sprintf(line, "uregex_openC_%d", v); open = dlsym(lib, line); }
    if (!open) { puts(lib ? "no pattern library" : dlerror()); return 2; }
    while (fgets(line, sizeof line, stdin)) {
        int status = 0;
        line[strcspn(line, "\n")] = 0;
        open(line, 0, 0, &status);
        n++;
        if (status > 0) { bad++; printf("BAD %d: %s\n", status, line); }
    }
    printf("%d patterns, %d bad\n", n, bad);
    fflush(stdout);
    _exit(bad != 0);
}
