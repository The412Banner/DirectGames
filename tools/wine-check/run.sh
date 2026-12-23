. /data/local/tmp/dg/env.sh
W="timeout 25 wine/bin/wine"
s=$(date +%s%N); $W t/check64.exe; echo "check64 rc $?"; e=$(date +%s%N); echo "first start ms $(((e-s)/1000000))"
s=$(date +%s%N); $W t/check64.exe >/dev/null 2>&1; e=$(date +%s%N); echo "warm start ms $(((e-s)/1000000))"
$W t/check32.exe; echo "check32 rc $?"
$W t/check64.exe >$TMPDIR/a 2>&1 & $W t/check32.exe >$TMPDIR/b 2>&1 & wait; grep -h sha $TMPDIR/a $TMPDIR/b
wine/bin/wineserver -k; sleep 1; ps -A -o NAME,ARGS | grep -iE 'wine|\.exe' | grep -v grep | head -5; echo end
