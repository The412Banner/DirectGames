fn main() {
    // Wine asks for this library under SDL's name.
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("android") {
        println!("cargo:rustc-link-arg-cdylib=-Wl,-soname,libSDL2-2.0.so");
    }
}
