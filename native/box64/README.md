# Box64 for x86-64 Wine

[Box64](https://github.com/ptitSeb/box64) (MIT) as an Android program, with six repairs (`android.patch`, made on 37a6acf7a, now on v0.4.6):

- After a signal Box64 jumps back into its loop with `longjmp`. Android's puts the signal mask back that
  was saved with the jump buffer, so a Wine thread could stay deaf to the server's signal for ever:
  Windows' services hung at the start.
- Box64's own `qsort_r` for Android moved its pivot while sorting, so lists came out unsorted. Wine then did
  not find its entries, for example some of `WINEDLLOVERRIDES`.
- A signal that came just when translated code was back from one of Box64's own C functions found leftovers of
  that function in the processor's registers. Box64 took them for the program's and even wrote them back into
  it. Wine calls such a function at every system call (`xsavec`), and Unity's memory management stops threads
  by signal, so its games crashed or stood still at random. Box64 had a check for this for LoongArch only
  (`arch_host_call`); now ARM64 has it, too.
- While Box64 translates new code, and in its own C functions, a signal was told outdated registers. Unity
  looks for what is still in use there and could throw away what is not. Now they are written down first.
- Android ends a program that closes a file twice (fdsan); a usual Linux does not mind. Steam's client does it
  at times. Now there is only a line in the log.
- Functions Box64 calls returned to a place that begins with 0xCC, Box64's own sign there. A debugger puts the
  same byte where it wants to stop, and programs packed with VMProtect look for it and then go astray. On a
  real machine there is an ordinary instruction, so now there is one here.

`glibc/` is a small x86-64 library with what Android's C library lacks for programs made for a usual Linux,
such as BattlEye's own library for Proton.

Built with `-DANDROID=1 -DARM_DYNAREC=1 -DBAD_SIGNAL=1 -DTERMUX=0 -DHAVE_TRACE=0`, Android level 28 or higher.

It also learned two libraries of Android that Wine's sound part uses: `libaaudio.so` and `liblog.so`.
