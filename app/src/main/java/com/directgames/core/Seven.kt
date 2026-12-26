package com.directgames.core

/** Unpacks .7z archives, also those inside an installer (native/stores/src/seven.rs). */
object Seven {
    init { System.loadLibrary("dgstores") }
    /** Takes what lies in the folder [inside] and begins there with a line of [only]; answers how many files. */
    @JvmStatic external fun unpack(file: String, inside: String, only: String, to: String): Int
}
