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
