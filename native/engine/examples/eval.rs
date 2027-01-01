//! Desktop accuracy and speed check. Reads `wav<TAB>reference` lines, prints `mode<TAB>index<TAB>text`.
//! cargo run --release --example eval -- model.tzf silero_vad.onnx tinypar.tpar en list.tsv [modes]
use std::time::Instant;

fn wav(path: &str) -> Vec<f32> {
    let b = std::fs::read(path).unwrap();
    let mut at = 12;
    let (mut fmt, mut bits, mut ch) = (1, 16, 1);
    while at + 8 <= b.len() {
        let n = u32::from_le_bytes(b[at + 4..at + 8].try_into().unwrap()) as usize;
        let d = &b[at + 8..(at + 8 + n).min(b.len())];
        match &b[at..at + 4] {
            b"fmt " => {
                fmt = u16::from_le_bytes([d[0], d[1]]);
                ch = u16::from_le_bytes([d[2], d[3]]) as usize;
                assert_eq!(u32::from_le_bytes(d[4..8].try_into().unwrap()), 16000);
                bits = u16::from_le_bytes([d[14], d[15]]);
            }
            b"data" => {
                assert_eq!(ch, 1);
                return match (fmt, bits) {
                    (_, 16) => d.chunks_exact(2).map(|c| i16::from_le_bytes([c[0], c[1]]) as f32 / 32768.0).collect(),
                    (3, 32) => d.chunks_exact(4).map(|c| f32::from_le_bytes(c.try_into().unwrap())).collect(),
                    x => panic!("format {x:?}"),
                };
            }
            _ => {}
        }
        at += 8 + n + (n & 1);
    }
    panic!("no data in {path}")
}

fn join(ws: &[tinyasr::Word], out: &mut String) {
    for w in ws {
        if !out.is_empty() && !w.join { out.push(' ') }
        out.push_str(&w.text);
    }
}

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let mut m = tinyasr::Models::load_file(&a[0], &a[1]).unwrap();
    if a[2] != "-" { m.set_para_file(Some(a[2].as_ref())).unwrap() }
    let modes = a.get(5).map(|s| s.as_str()).unwrap_or("file4,session");
    let list = std::fs::read_to_string(&a[4]).unwrap();
    let clips: Vec<Vec<f32>> = list.lines().map(|l| wav(l.split('\t').next().unwrap())).collect();
    let secs: f32 = clips.iter().map(|c| c.len() as f32 / 16000.0).sum();
    for mode in modes.split(',') {
        let t = Instant::now();
        for (i, pcm) in clips.iter().enumerate() {
            let mut out = String::new();
            if let Some(beam) = mode.strip_prefix("file") {
                let mut f = tinyasr::Transcription::new(&m, &a[3], beam.parse().unwrap()).unwrap();
                for c in pcm.chunks(1600) {
                    f.push(c);
                    while let Some(ws) = f.next() { join(&ws, &mut out) }
                }
                f.finish();
                while let Some(ws) = f.next() { join(&ws, &mut out) }
            } else {
                let mut s = tinyasr::Session::new(&m, &a[3], Default::default()).unwrap();
                let mut words = vec![];
                let mut ev = vec![];
                for c in pcm.chunks(1600) { ev.extend(s.push(c)) }
                ev.extend(s.finish());
                for e in ev {
                    match e {
                        tinyasr::Event::Commit(w) => words.extend(w),
                        tinyasr::Event::Replace(w) => words = w,
                        _ => {}
                    }
                }
                join(&words, &mut out);
            }
            println!("{mode}\t{i}\t{}", out.replace('\n', "\\n"));
        }
        eprintln!("{mode}: {secs:.0}s audio in {:.1}s = {:.0}x", t.elapsed().as_secs_f32(), secs / t.elapsed().as_secs_f32());
    }
}
