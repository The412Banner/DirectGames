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

#include <errno.h>
#include <poll.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/un.h>
#include <unistd.h>

#include "winedirect.h"

struct dg_message welcome;

static int link_fd = -1;

/* Room for one file descriptor beside a message. */
union control
{
    char           bytes[CMSG_SPACE( sizeof(int) )];
    struct cmsghdr align;
};

void link_send( const struct dg_message *msg, int fd )
{
    struct iovec iov = { (void *)msg, sizeof(*msg) };
    struct msghdr hdr = { .msg_iov = &iov, .msg_iovlen = 1 };
    union control control;

    if (link_fd == -1) return;
    if (fd != -1)
    {
        struct cmsghdr *c;
        memset( &control, 0, sizeof(control) );
        hdr.msg_control = control.bytes;
        hdr.msg_controllen = sizeof(control.bytes);
        c = CMSG_FIRSTHDR( &hdr );
        c->cmsg_level = SOL_SOCKET;
        c->cmsg_type = SCM_RIGHTS;
        c->cmsg_len = CMSG_LEN( sizeof(int) );
        memcpy( CMSG_DATA( c ), &fd, sizeof(int) );
    }
    while (sendmsg( link_fd, &hdr, MSG_NOSIGNAL ) == -1 && errno == EINTR) continue;
}

BOOL link_receive( struct dg_message *msg, int *fd )
{
    union control control;
    struct iovec iov = { msg, sizeof(*msg) };
    struct msghdr hdr = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control.bytes,
                          .msg_controllen = sizeof(control.bytes) };
    struct cmsghdr *c;
    ssize_t n;

    *fd = -1;
    do n = recvmsg( link_fd, &hdr, MSG_CMSG_CLOEXEC );
    while (n == -1 && errno == EINTR);
    if (n > 0 && (c = CMSG_FIRSTHDR( &hdr )) && c->cmsg_type == SCM_RIGHTS) memcpy( fd, CMSG_DATA( c ), sizeof(int) );
    return n == sizeof(*msg);
}

/* DG_SOCKET is the app's name in the abstract socket namespace. */
BOOL link_open(void)
{
    struct sockaddr_un addr = { .sun_family = AF_UNIX };
    struct dg_message hello = { DG_HELLO, { DG_LINK_VERSION, DG_ROLE_WINDOWS, getpid() } };
    const char *name = getenv( "DG_SOCKET" );
    size_t len;

    if (!name || !*name || (len = strlen( name )) >= sizeof(addr.sun_path) - 1) return FALSE;
    memcpy( addr.sun_path + 1, name, len );
    if ((link_fd = socket( AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0 )) == -1) return FALSE;
    if (!connect( link_fd, (struct sockaddr *)&addr, offsetof( struct sockaddr_un, sun_path ) + 1 + len ))
    {
        int fd;
        link_send( &hello, -1 );
        if (link_receive( &welcome, &fd ) && welcome.kind == DG_WELCOME) return TRUE;
    }
    close( link_fd );
    link_fd = -1;
    return FALSE;
}

int memory_file( const char *name, size_t size, void **map )
{
    int fd = syscall( SYS_memfd_create, name, 1 /* MFD_CLOEXEC */ );

    if (fd == -1) return -1;
    if (!ftruncate( fd, size ) &&
        (*map = mmap( NULL, size, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0 )) != MAP_FAILED)
        return fd;
    close( fd );
    return -1;
}
