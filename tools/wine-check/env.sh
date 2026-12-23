D=/data/local/tmp/dg; export HOME=$D/home USER=player TMPDIR=$D/tmp WINEPREFIX=${P:-$D/pfx} 
mkdir -p $HOME $TMPDIR
export LD_LIBRARY_PATH=$D/help:/system/lib64 PATH=$D/wine/bin:$PATH WINEDEBUG=${WD:-fixme-all,err+all} HODLL=libwow64fex.dll
export WINEDLLOVERRIDES="mscoree,mshtml,winemenubuilder.exe="
export FONTCONFIG_PATH=$D/help WINEESYNC=1
cd $D
