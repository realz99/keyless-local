// Run via ./smoke.sh with an optional 16 kHz mono signed PCM16 little-endian raw recording.
use keyless_engine::Engine;
fn main() {
    let a: Vec<_> = std::env::args().skip(1).collect();
    let engine = Engine::load(&a[0], &a[1], Some(&a[2]), 2).unwrap();
    for lang in if a[0].ends_with("dev.tzf") { vec!["en","ru","uk"] } else { vec!["en","es","it","pt"] } {
        assert!(engine.langs().iter().any(|s| s == lang));
        let mut take=engine.dictate(lang,&[],4,true).unwrap();
        for _ in 0..40 { take.push(&[0.0;800]); }
        assert!(take.finish().is_empty());
        println!("{lang} loaded, silence produced no text");
    }
    if let Some(path)=a.get(3) {
        let bytes=std::fs::read(path).unwrap();
        let samples: Vec<_>=bytes.chunks_exact(2).map(|b|i16::from_le_bytes([b[0],b[1]]) as f32 / 32768.0).collect();
        let mut take=engine.dictate("en",&[],4,true).unwrap();
        let mut preview=false;
        for chunk in samples.chunks(800) {
            take.push(chunk);
            preview |= !take.preview().is_empty();
        }
        println!("Live preview produced words = {preview}");
        let text=take.finish();
        assert!(!text.is_empty());
        println!("{text}");
    }
}
