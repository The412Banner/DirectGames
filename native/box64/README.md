# Box64 for x86-64 Wine

[Box64](https://github.com/ptitSeb/box64) (MIT) as an Android program, with two repairs (`android.patch`, made on 37a6acf7a):

- After a signal Box64 jumps back into its loop with `longjmp`. Android's puts the signal mask back that
  was saved with the jump buffer, so a Wine thread could stay deaf to the server's signal for ever:
  Windows' services hung at the start.
- Box64's own `qsort_r` for Android moved its pivot while sorting, so lists came out unsorted. Wine then did
  not find its entries, for example some of `WINEDLLOVERRIDES`.

Built with `-DANDROID=1 -DARM_DYNAREC=1 -DBAD_SIGNAL=1 -DTERMUX=0 -DHAVE_TRACE=0`, Android level 28 or higher.

It also learned two libraries of Android that Wine's sound part uses: `libaaudio.so` and `liblog.so`.
