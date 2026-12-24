// Games share the files of Windows itself: a game's own Windows folder holds links to them. Wine's
// server follows a link when a program deletes or changes such a file, and the file was gone or
// changed for every game. With this in the server, only the game's own folder changes: what is
// deleted is the link, and before anything is written the link becomes a copy.
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static char *(*resolve)(const char *, char *);
static char root[PATH_MAX], games[PATH_MAX], plain[PATH_MAX];

__attribute__((constructor)) static void start(void) {
    resolve = (char *(*)(const char *, char *))dlsym(RTLD_NEXT, "realpath");
    const char *r = getenv("DG_SHARED");
    char at[PATH_MAX];
    if (r && resolve && resolve(r, at) && strlen(at) < PATH_MAX - 8) {
        sprintf(root, "%s/", at);
        sprintf(games, "%s/games/", at);
        snprintf(plain, sizeof(plain), "%s/", r);
    }
    // Nothing the server might start needs it.
    unsetenv("LD_PRELOAD");
}

// Whether [name] is itself a link to a file that belongs to all games; [target] gets that file.
static int shared(const char *name, char *target) {
    struct stat st;
    if (!root[0] || lstat(name, &st) || !S_ISLNK(st.st_mode) || !resolve(name, target)) return 0;
    if (strncmp(target, root, strlen(root)) || !strncmp(target, games, strlen(games))) return 0;
    return !stat(target, &st) && S_ISREG(st.st_mode);
}

// A link to a shared file that is gone: a new file must not come into being there.
static int stale(const char *name) {
    char target[PATH_MAX];
    struct stat st;
    ssize_t n = root[0] && !lstat(name, &st) && S_ISLNK(st.st_mode) && stat(name, &st) ? readlink(name, target, sizeof(target) - 1) : -1;
    if (n < 0) return 0;
    target[n] = 0;
    return !strncmp(target, root, strlen(root)) || !strncmp(target, plain, strlen(plain));
}

// Puts a copy of [target] in the place of the link [name].
static int own(const char *name, const char *target) {
    char next[PATH_MAX], data[65536];
    if (snprintf(next, sizeof(next), "%s.dg~", name) >= (int)sizeof(next)) return -1;
    int from = openat(AT_FDCWD, target, O_RDONLY | O_CLOEXEC);
    if (from < 0) return -1;
    int to = openat(AT_FDCWD, next, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0700);
    ssize_t n = to < 0 ? -1 : 1;
    while (n > 0 && (n = read(from, data, sizeof(data))) > 0)
        for (ssize_t at = 0, w; at < n; at += w) if ((w = write(to, data + at, n - at)) <= 0) { n = -1; break; }
    close(from);
    if (to >= 0) close(to);
    if (n < 0 || rename(next, name)) { unlink(next); errno = EACCES; return -1; }
    return 0;
}

__attribute__((visibility("default"))) int open(const char *name, int flags, ...) {
    mode_t mode = 0;
    if (flags & (O_CREAT | O_TMPFILE)) { va_list a; va_start(a, flags); mode = va_arg(a, int); va_end(a); }
    char target[PATH_MAX];
    if ((flags & O_ACCMODE) != O_RDONLY && shared(name, target) && own(name, target)) return -1;
    if ((flags & O_CREAT) && stale(name)) unlink(name);
    return openat(AT_FDCWD, name, flags, mode);
}

// The server asks for a file's real name and later deletes or renames that one: it gets the link's.
__attribute__((visibility("default"))) char *realpath(const char *name, char *out) {
    char target[PATH_MAX], folder[PATH_MAX];
    const char *last = name ? strrchr(name, '/') : NULL;
    if (!last || !shared(name, target)) return resolve ? resolve(name, out) : NULL;
    if (last - name >= PATH_MAX) return resolve(name, out);
    memcpy(folder, name, last - name);
    folder[last - name] = 0;
    char *at = resolve(folder[0] ? folder : "/", target);
    if (!at || strlen(at) + strlen(last) >= PATH_MAX) return NULL;
    if (!out && !(out = malloc(PATH_MAX))) return NULL;
    strcpy(out, at);
    return strcat(out, last);
}
