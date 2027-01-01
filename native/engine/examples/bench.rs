//! What a dictation costs on a device: bench model.tzf silero_vad.onnx tinypar.tpar threads clip.wav...
//! Feeds 50 ms pieces at the speed of speech, as the app does. Pin it to the big cores with taskset.
use std::time::{Duration, Instant};

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let t = Instant::now();
    let e = keyless_engine::Engine::load(&a[0], &a[1], Some(&a[2]), a[3].parse().unwrap()).unwrap();
    println!("load {:?}", t.elapsed());
    for clip in &a[4..] {
        let b = std::fs::read(clip).unwrap(); // 16 kHz mono s16le, no header
        let pcm: Vec<f32> = b.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect();
        for live in [false, true] {
            let mut d = e.dictate("en", &[], 4, live).unwrap();
            let start = Instant::now();
            let (mut busy, mut worst) = (Duration::ZERO, Duration::ZERO);
            for (i, c) in pcm.chunks(800).enumerate() {
                let due = Duration::from_millis(50 * (i as u64 + 1));
                std::thread::sleep(due.saturating_sub(start.elapsed()));
                let t = Instant::now();
                d.push(c);
                busy += t.elapsed();
                worst = worst.max(t.elapsed());
            }
            let late = start.elapsed().saturating_sub(Duration::from_millis(50 * pcm.len().div_ceil(800) as u64));
            let t = Instant::now();
            let s = d.finish();
            println!("{:.1}s live={live}: busy {busy:.2?}, worst step {worst:.0?}, behind {late:.0?}, finish {:.0?}: {s}", pcm.len() as f32 / 16000.0, t.elapsed());
        }
    }
}
