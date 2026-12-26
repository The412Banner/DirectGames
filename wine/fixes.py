#!/usr/bin/env python3
"""Small fixes in the Wine source our parts are built from. fixes.py WINE - safe to run again."""
import sys
from pathlib import Path

wine = Path(sys.argv[1])


def change(name, done, *pairs):
    p = wine / name
    s = p.read_text()
    if done in s:
        return
    for old, new in pairs:
        assert s.count(old) == 1, (name, old, s.count(old))
        s = s.replace(old, new)
    assert done in s
    p.write_text(s)
    print("fixed", name)


# From newer Wine: an old game's list of input devices was filled far past its end (DiRT Showdown with a controller).
p = wine / "dlls/wow64win/user.c"
s = p.read_text()
i = s.index("NTSTATUS WINAPI wow64_NtUserGetRawInputDeviceList(")
j = s.index("\n}\n", i)
part = s[i:j]
if "i < ret" not in part:
    assert part.count("i < *count") == 1
    p.write_text(s[:i] + part.replace("i < *count", "i < ret") + s[j:])
    print("fixed", p)

# Newer Androids refuse apps the list of network devices: if_nameindex gives nothing. Wine went on with
# that nothing, its driver broke down in the middle of the request, and a program that had asked for the
# network cards waited for ever (GOG's Galaxy.dll does at the start: Timespinner, Crypt of the NecroDancer).
# The addresses may be read, and they name their devices.
change("dlls/nsiproxy.sys/ndis.c", "interfaces_from_addresses",
       ("#include <pthread.h>\n", "#include <pthread.h>\n#include <ifaddrs.h>\n"),
       ("static unsigned int update_if_table( void )\n{\n    struct if_nameindex *indices = if_nameindex(), *entry;\n",
        """static unsigned int interfaces_from_addresses( void )
{
    unsigned int index, append_count = 0;
    struct ifaddrs *addrs, *addr;

    if (getifaddrs( &addrs )) return 0;
    for (addr = addrs; addr; addr = addr->ifa_next)
    {
        if (!addr->ifa_name || !(index = if_nametoindex( addr->ifa_name ))) continue;
        if (!find_entry_from_index( index ) && add_entry( index, addr->ifa_name )) ++append_count;
    }
    freeifaddrs( addrs );
    return append_count;
}

static unsigned int update_if_table( void )
{
    struct if_nameindex *indices = if_nameindex(), *entry;
"""),
       ("    for (entry = indices; entry->if_index; entry++)\n", "    if (!indices) append_count = interfaces_from_addresses();\n    for (entry = indices; entry && entry->if_index; entry++)\n"),
       ("    if_freenameindex( indices );\n", "    if (indices) if_freenameindex( indices );\n"))

# They hide each card's own address too, and with it what kind of card it is: a program saw its Wi-Fi as "something"
# without an address. Online games send that address to their servers (Brawlhalla: "incorrect version" without one).
# So the kind comes from the card's flags, and the address is one made up for this phone, always the same
# (DG_NETWORK_ID, from the app). 02 at its start says that it is not a maker's number.
change("dlls/nsiproxy.sys/ndis.c", "hidden_physical",
       ("#if defined (SIOCGIFHWADDR) && defined (HAVE_STRUCT_IFREQ_IFR_HWADDR)\nstatic NTSTATUS if_get_physical(",
        """#if defined (SIOCGIFHWADDR) && defined (HAVE_STRUCT_IFREQ_IFR_HWADDR)
static void hidden_physical( int fd, struct ifreq *ifr, UINT *type, IF_PHYSICAL_ADDRESS *phys_addr )
{
    const char *id = getenv( "DG_NETWORK_ID" ), *c;
    ULONGLONG hash = 0xcbf29ce484222325;
    int i;

    if (ioctl( fd, SIOCGIFFLAGS, ifr )) return;
    if (ifr->ifr_flags & IFF_LOOPBACK) *type = MIB_IF_TYPE_LOOPBACK;
    else if (ifr->ifr_flags & IFF_POINTOPOINT) *type = MIB_IF_TYPE_PPP;
    else if ((ifr->ifr_flags & IFF_BROADCAST) && !(ifr->ifr_flags & IFF_NOARP))
    {
        for (c = id ? id : ""; *c; c++) hash = (hash ^ (unsigned char)*c) * 0x100000001b3;
        for (c = ifr->ifr_name; *c; c++) hash = (hash ^ (unsigned char)*c) * 0x100000001b3;
        *type = strncmp( ifr->ifr_name, "wlan", 4 ) ? MIB_IF_TYPE_ETHERNET : IF_TYPE_IEEE80211;
        phys_addr->Length = ETH_ALEN;
        phys_addr->Address[0] = 2;
        for (i = 1; i < ETH_ALEN; i++) phys_addr->Address[i] = hash >> (8 * i);
    }
}

static NTSTATUS if_get_physical("""),
       ("""    if (ioctl( fd, SIOCGIFHWADDR, &ifr ))
    {
        ret = STATUS_DEVICE_DATA_ERROR;
""", """    if (ioctl( fd, SIOCGIFHWADDR, &ifr ))
    {
        if (errno == EACCES || errno == EPERM) hidden_physical( fd, &ifr, type, phys_addr );
        else ret = STATUS_DEVICE_DATA_ERROR;
"""))

# Where they do not hide it, it is one made by chance for each Wi-Fi (the second bit of its first byte says so), and
# another after a restart. Copy protections then see a new computer each time (EA: "too many computers"). From the
# layers' stable_mac.patch, which our own build of this file had lost.
change("dlls/nsiproxy.sys/ndis.c", "made by chance",
       ("    if_get_physical( name, &entry->if_type, &entry->if_phys_addr );\n",
        """    if_get_physical( name, &entry->if_type, &entry->if_phys_addr );
#if defined (SIOCGIFHWADDR) && defined (HAVE_STRUCT_IFREQ_IFR_HWADDR)
    if (entry->if_phys_addr.Length == ETH_ALEN && (entry->if_phys_addr.Address[0] & 2)) /* made by chance */
    {
        int fd = socket( PF_INET, SOCK_DGRAM, 0 );
        struct ifreq ifr;

        memset( &ifr, 0, sizeof(ifr) );
        memcpy( ifr.ifr_name, name, min( strlen( name ), sizeof(ifr.ifr_name) - 1 ) );
        if (fd != -1)
        {
            hidden_physical( fd, &ifr, &entry->if_type, &entry->if_phys_addr );
            close( fd );
        }
    }
#endif
"""))

# And they hide the lists of routes. Wine then had no answer to "which card leads to the internet", which online games
# ask before they sign in (Brawlhalla). A question that is never sent (connect on UDP) shows the card the system
# itself would take; the router's address comes from the app (DG_GATEWAY, DG_GATEWAY6). What is found is written down
# as the hidden files would have it, so that the code that reads them stays as it is.
change("dlls/nsiproxy.sys/ip.c", "routes_from_addresses",
       ("struct ipv4_route_data\n{\n", """#ifdef __linux__
static FILE *routes_from_addresses( int family )
{
    const char *gateway = getenv( family == AF_INET ? "DG_GATEWAY" : "DG_GATEWAY6" );
    union { struct sockaddr sa; struct sockaddr_in v4; struct sockaddr_in6 v6; } far, own;
    socklen_t len = sizeof(own);
    struct ifaddrs *addrs, *addr;
    FILE *fp = NULL;
    int fd, i;

    memset( &far, 0, sizeof(far) );
    far.sa.sa_family = family;
    if (family == AF_INET)
    {
        far.v4.sin_port = htons( 53 );
        inet_pton( family, "1.1.1.1", &far.v4.sin_addr );
    }
    else
    {
        far.v6.sin6_port = htons( 53 );
        inet_pton( family, "2606:4700:4700::1111", &far.v6.sin6_addr );
    }
    if ((fd = socket( family, SOCK_DGRAM | SOCK_CLOEXEC, 0 )) == -1) return NULL;
    i = connect( fd, &far.sa, family == AF_INET ? sizeof(far.v4) : sizeof(far.v6) ) || getsockname( fd, &own.sa, &len );
    close( fd );
    if (i || getifaddrs( &addrs )) return NULL;

    for (addr = addrs; addr && !fp; addr = addr->ifa_next)
    {
        if (!addr->ifa_addr || !addr->ifa_netmask || addr->ifa_addr->sa_family != family) continue;
        if (family == AF_INET)
        {
            struct in_addr ip = ((struct sockaddr_in *)addr->ifa_addr)->sin_addr, mask = ((struct sockaddr_in *)addr->ifa_netmask)->sin_addr, hop;

            if (ip.s_addr != own.v4.sin_addr.s_addr || !(fp = fmemopen( NULL, 1024, "w+" ))) continue;
            if (!gateway || inet_pton( family, gateway, &hop ) != 1) hop.s_addr = (ip.s_addr & mask.s_addr) | htonl( 1 );
            fprintf( fp, "Iface\\tDestination\\tGateway\\n" );
            fprintf( fp, "%s\\t%08X\\t%08X\\t%04X\\t0\\t0\\t0\\t%08X\\n", addr->ifa_name, 0, hop.s_addr, RTF_UP | RTF_GATEWAY, 0 );
            fprintf( fp, "%s\\t%08X\\t%08X\\t%04X\\t0\\t0\\t0\\t%08X\\n", addr->ifa_name, ip.s_addr & mask.s_addr, 0, RTF_UP, mask.s_addr );
        }
        else
        {
            struct in6_addr hop;

            if (memcmp( &((struct sockaddr_in6 *)addr->ifa_addr)->sin6_addr, &own.v6.sin6_addr, sizeof(hop) ) || !(fp = fmemopen( NULL, 1024, "w+" ))) continue;
            if (!gateway || inet_pton( family, gateway, &hop ) != 1) memset( &hop, 0, sizeof(hop) );
            fprintf( fp, "%032x 00 %032x 00 ", 0, 0 );
            for (i = 0; i < 16; i++) fprintf( fp, "%02x", hop.s6_addr[i] );
            fprintf( fp, " 00000400 00000000 00000000 %08x %s\\n", RTF_UP | RTF_GATEWAY, addr->ifa_name );
        }
    }
    freeifaddrs( addrs );
    if (fp) rewind( fp );
    return fp;
}
#endif

struct ipv4_route_data
{
"""),
       ('if (!(fp = fopen( "/proc/net/route", "r" ))) return', 'if (!(fp = fopen( "/proc/net/route", "r" )) && !(fp = routes_from_addresses( AF_INET ))) return'),
       ('if (!(fp = fopen( "/proc/net/ipv6_route", "r" )))\n', 'if (!(fp = fopen( "/proc/net/ipv6_route", "r" )) && !(fp = routes_from_addresses( AF_INET6 )))\n'))
