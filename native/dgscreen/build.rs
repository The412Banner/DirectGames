fn main() {
    // The display layer functions arrived with Android 10; the app needs Android 11.
    println!("cargo:rustc-link-arg=--target=aarch64-linux-android30");
    println!("cargo:rustc-link-lib=android");
    println!("cargo:rustc-link-lib=nativewindow");
    println!("cargo:rustc-link-lib=log");
    println!("cargo:rustc-link-lib=EGL");
    println!("cargo:rustc-link-lib=GLESv3");
}
