#!/usr/bin/env python3
"""ONLY FOR A TEST, never merged. Says which server was asked and what it answered, and how the password store fared.
No query, no header, no content, no digits of a path, no full name of an entry."""
import sys
from pathlib import Path
w = Path(sys.argv[1])
p = w / "dlls/winhttp/request.c"; s = p.read_text()
a = "static DWORD receive_response( struct request *request )\n{"
assert s.count(a) == 1
s = s.replace(a, r'''static void dg_said( struct request *request, DWORD status, DWORD err )
{
    WCHAR path[160]; const WCHAR *f = request->path; unsigned int i = 0;
    while (f && *f && *f != '?' && *f != '#' && i < 159) { path[i++] = (*f >= '0' && *f <= '9') ? '#' : *f; f++; }
    path[i] = 0;
    ERR( "DGSAID %s %s%s -> %lu error %lu\n", debugstr_w(request->verb), debugstr_w(request->connect->hostname), debugstr_w(path), status, err );
}

''' + a)
b = "    DWORD ret, size, query, status;\n\n    TRACE( \"request state %d.\\n\", request->state );"
assert s.count(b) == 1
s = s.replace(b, b.replace("query, status;", "query, status = 0;"))
i = s.index(a); j = s.index("done:\n    if (!ret)\n", i)
s = s[:j] + "done:\n    if (status || ret) dg_said( request, status, ret );\n    if (!ret)\n" + s[j + len("done:\n    if (!ret)\n"):]
p.write_text(s)
p = w / "dlls/advapi32/cred.c"; s = p.read_text()
m = "WINE_DEFAULT_DEBUG_CHANNEL(cred);\n"
assert s.count(m) == 1
s = s.replace(m, m + r'''
static BOOL dg_ok( const char *f ) { ERR( "DGSAID %s ok\n", f ); return TRUE; }
static void dg_bad( const char *f, DWORD e ) { ERR( "DGSAID %s error %lu\n", f, e ); SetLastError( e ); }
static void dg_name( const char *f, const WCHAR *n, DWORD size )
{
    WCHAR b[24]; unsigned int i = 0, l = n ? lstrlenW( n ) : 0;
    while (n && n[i] && n[i] != '|' && i < 23) { b[i] = (n[i] >= '0' && n[i] <= '9') ? '#' : n[i]; i++; }
    b[i] = 0; ERR( "DGSAID %s %s... name of %u, content of %lu\n", f, debugstr_w(b), l, size );
}
''')
for fn, name, size in (("CredWriteW(PCREDENTIALW", "Credential ? Credential->TargetName : NULL", "Credential ? Credential->CredentialBlobSize : 0"), ("CredReadW(LPCWSTR", "TargetName", "0"), ("CredEnumerateW(LPCWSTR", "Filter", "0"), ("CredDeleteW(LPCWSTR", "TargetName", "0")):
    i = s.index("BOOL WINAPI " + fn); j = s.index("\n}\n", i); f = s[i:j]
    k = f.index("    TRACE(")
    f = f[:k] + "    dg_name( __func__, %s, %s );\n" % (name, size) + f[k:]
    f = f.replace("SetLastError(", "dg_bad(__func__, ").replace("return TRUE;", "return dg_ok(__func__);")
    if "Enumerate" in fn: f = f.replace("return dg_ok(__func__);", '{ ERR( "DGSAID CredEnumerateW found %lu\\n", *Count ); return TRUE; }')
    s = s[:i] + f + s[j:]
p.write_text(s)
print("diagnosis in")
