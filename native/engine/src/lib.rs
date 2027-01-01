//! Keyless's speech engine: TinyASR behind a small surface the Android app can call.

use std::sync::Arc;

use tinyasr::{Event, Models, Options, SAMPLE_RATE, Session, Transcription, Word};

#[cfg(target_os = "android")]
mod android;

/// How strongly the user's own words are preferred (tinyasr's default is 1.3).
const WORD_SCORE: f32 = 1.5;
/// tinyasr drops phrases past this many.
const MAX_WORDS: usize = 64;

pub struct Engine {
    models: Arc<Models>,
}

impl Engine {
    pub fn load(asr: &str, vad: &str, para: Option<&str>, threads: usize) -> Result<Engine, String> {
        let mut m = Models::load_file(asr, vad).map_err(|e| format!("cannot load the speech model: {e}"))?;
        // Paragraphs are a nicety: dictation must work without them.
        if let Some(p) = para {
            let _ = m.set_para_file(Some(p.as_ref()));
        }
        m.set_threads(threads.max(1));
        Ok(Engine { models: Arc::new(m) })
    }

    pub fn langs(&self) -> Vec<String> {
        self.models.langs().into_iter().map(String::from).collect()
    }

    pub fn dictate(&self, lang: &str, words: &[String], beam: usize, live: bool) -> Result<Dictation, String> {
        let models = Arc::clone(&self.models);
        // SAFETY: `models` lives on the heap and is only ever read. The Arc kept in `Dictation` outlives both
        // borrowers, which are declared, and so dropped, before it.
        let m: &'static Models = unsafe { &*Arc::as_ptr(&models) };
        let words: Vec<&str> = words.iter().map(|w| w.trim()).filter(|w| !w.is_empty()).take(MAX_WORDS).collect();
        let mut full = Transcription::new(m, lang, beam)?;
        full.set_context_phrases(&words, WORD_SCORE);
        let live = if live {
            let start = std::time::Instant::now();
            let clock: Box<dyn Fn() -> f64> = Box::new(move || start.elapsed().as_secs_f64());
            // As cheap as it gets: this text is only looked at.
            let mut s = Session::new(m, lang, Options { clock: Some(clock), beam: 1, low_cpu: true, ..Default::default() })?;
            s.set_context_phrases(&words, WORD_SCORE);
            Some(s)
        } else {
            None
        };
        Ok(Dictation { full, live, text: String::new(), shown: String::new(), open: String::new(), samples: 0, _models: models })
    }
}

/// One recording. `full` writes the text that is kept, sentence by sentence while the person is still speaking, so
/// little is left to do at the end. `live` only feeds the preview.
pub struct Dictation {
    full: Transcription<'static>,
    live: Option<Session<'static>>,
    text: String,
    shown: String,
    open: String,
    samples: usize,
    _models: Arc<Models>,
}

impl Dictation {
    /// Hears more audio (16 kHz mono).
    pub fn push(&mut self, pcm: &[f32]) {
        self.samples += pcm.len();
        self.full.push(pcm);
        while let Some(ws) = self.full.next() {
            append(&ws, &mut self.text);
        }
        if let Some(s) = &mut self.live {
            for e in s.push(pcm) {
                match e {
                    Event::Commit(ws) => {
                        append(&ws, &mut self.shown);
                        self.open.clear();
                    }
                    Event::Replace(ws) => {
                        self.shown.clear();
                        append(&ws, &mut self.shown);
                    }
                    Event::Partial { open, tail } => {
                        self.open.clear();
                        append(&open, &mut self.open);
                        append(&tail, &mut self.open);
                    }
                    Event::Eou { .. } => {}
                }
            }
        }
    }

    /// What has been heard so far, for display only.
    pub fn preview(&self) -> String {
        if self.live.is_none() {
            return self.text.clone();
        }
        match (self.shown.is_empty(), self.open.is_empty()) {
            (_, true) => self.shown.clone(),
            (true, _) => self.open.clone(),
            _ => format!("{} {}", self.shown, self.open),
        }
    }

    /// Ends the recording and returns the whole text.
    pub fn finish(mut self) -> String {
        self.live = None;
        self.full.finish();
        while let Some(ws) = self.full.next() {
            append(&ws, &mut self.text);
        }
        std::mem::take(&mut self.text).trim().to_string()
    }

    pub fn seconds(&self) -> f32 {
        self.samples as f32 / SAMPLE_RATE as f32
    }
}

/// Words with their spaces. A line break stands alone: no spaces around it.
fn append(ws: &[Word], out: &mut String) {
    for w in ws {
        let broken = w.text.starts_with('\n') || out.ends_with('\n');
        if !out.is_empty() && !w.join && !broken {
            out.push(' ');
        }
        out.push_str(&w.text);
    }
}

/// Which of `candidates` is spoken, or None when nothing was said.
pub struct Detector(tinyasr::lid::Model);

impl Detector {
    pub fn load(model: &str, vad: &str, threads: usize) -> Result<Detector, String> {
        let mut m = tinyasr::lid::Model::from_file(model).map_err(|e| format!("cannot load the language detector: {e}"))?;
        let vad = std::fs::read(vad).map_err(|e| e.to_string())?;
        m.set_vad(&vad)?;
        m.set_threads(threads.max(1));
        Ok(Detector(m))
    }

    pub fn detect(&self, pcm: &[f32], candidates: &[&str]) -> Option<(String, f32)> {
        self.0.detect(pcm, candidates)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn w(text: &str, join: bool) -> Word {
        Word { text: text.into(), start: 0.0, end: 0.0, join }
    }

    #[test]
    fn spaces_and_breaks() {
        let mut s = String::new();
        append(&[w("Hello,", false), w("world.", false), w("\n\n", true), w("Next", false), w("one", false)], &mut s);
        assert_eq!(s, "Hello, world.\n\nNext one");
        s.clear();
        append(&[w("你", false), w("好", true)], &mut s);
        assert_eq!(s, "你好");
    }
}
