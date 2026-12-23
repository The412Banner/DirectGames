fn main() {
    println!("cargo:rustc-link-lib=nativewindow");
    // Wine opens this library as libvulkan.so.1.
    println!("cargo:rustc-link-arg-cdylib=-Wl,-soname,libdgvk.so");
}
