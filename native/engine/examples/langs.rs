//! Prints each model's language codes: cargo run --release --example langs -- silero_vad.onnx *.tzf
fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    for p in &a[1..] {
        let m = tinyasr::Models::load_file(p, &a[0]).unwrap();
        println!("{}\t{}", std::path::Path::new(p).file_stem().unwrap().to_str().unwrap(), m.langs().join(","));
    }
}
