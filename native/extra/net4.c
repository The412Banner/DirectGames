// Loaded into the game's programs only where the network offers IPv6 that leads nowhere, or by the user's wish
// (DG_IPV4=1): names are then looked up as IPv4 only. A program that takes the first address it is given would
// otherwise wait 20 seconds and more for each one.
#include <dlfcn.h>
#include <netdb.h>
#include <string.h>
#include <sys/socket.h>

__attribute__((visibility("default"))) int getaddrinfo(const char *node, const char *service, const struct addrinfo *hints, struct addrinfo **found)
{
    static int (*next)(const char *, const char *, const struct addrinfo *, struct addrinfo **);
    struct addrinfo only;

    if (!next) next = (__typeof__(next))dlsym(RTLD_NEXT, "getaddrinfo");
    if (!next) return EAI_SYSTEM;
    // An address written out is taken as it is.
    if (!node || strchr(node, ':') || (hints && hints->ai_family != AF_UNSPEC)) return next(node, service, hints, found);
    if (hints) only = *hints; else memset(&only, 0, sizeof(only));
    only.ai_family = AF_INET;
    return next(node, service, &only, found);
}
