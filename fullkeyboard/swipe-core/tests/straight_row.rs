//! A straight swipe along the middle row from س to م (owner's report via the strip helper, 14 Dec: Rust gave «سن»,
//! Java «سلام»). Set SWIPE_PARITY_DIR; prints top candidates per tuning and end point, and asserts the chosen tuning puts «سلام» first.
use mirza_swipe_core::{Decoder, Key, Tuning, Word};
use std::collections::HashMap;
use std::{env, fs};

#[test]
fn straight_row() {
    let Ok(dir) = env::var("SWIPE_PARITY_DIR") else { return };
    let read = |n: &str| fs::read_to_string(format!("{dir}/{n}")).unwrap();
    let keys: Vec<Key> = read("keys.tsv").lines().map(|l| {
        let f: Vec<i32> = l.split('\t').map(|v| v.parse().unwrap()).collect();
        Key { x: f[0], y: f[1], width: f[2], height: f[3], edge_left: f[4] == 1, edge_right: f[5] == 1, edge_top: f[6] == 1, edge_bottom: f[7] == 1 }
    }).collect();
    let pair = |t: String| -> Vec<(u16, u32)> { t.lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.parse().unwrap(), b.parse().unwrap()) }).collect() };
    let chars: HashMap<u16, usize> = pair(read("chars.tsv")).into_iter().map(|(a, b)| (a, b as usize)).collect();
    let fold: HashMap<u16, u16> = pair(read("fold.tsv")).into_iter().map(|(a, b)| (a, b as u16)).collect();
    let cfg: Vec<f64> = read("config.tsv").lines().map(|v| v.parse().unwrap()).collect();
    let words: Vec<Word> = read("words.tsv").lines().filter(|l| !l.is_empty()).map(|l| { let (w, f) = l.rsplit_once('\t').unwrap(); Word { chars: w.encode_utf16().collect(), frequency: f.parse().unwrap() } }).collect();
    let base = Tuning { coverage_factor: cfg[4], coverage_tolerance: cfg[5], shape_factor: cfg[6], shape_free: cfg[7], shape_pool: cfg[8] as usize, ..Tuning::default() };
    for (label, t) in [("java", base), ("chosen", Tuning { skip_corner_penalty: 60.0, log_prior: 640.0, ..base }), ("skip only", Tuning { skip_corner_penalty: 60.0, ..base }), ("prior only", Tuning { log_prior: 640.0, ..base })] {
        let mut d = Decoder::new(cfg[0], cfg[1] as usize, cfg[2] as i32, cfg[3] as i32, keys.clone(), chars.clone(), fold.clone(), t);
        d.set_words(words.iter().map(|w| Word { chars: w.chars.clone(), frequency: w.frequency }).collect());
        for end in [348, 330, 315] {
            d.clear_gesture();
            let mut x = 61;
            while x <= end { d.add_point(x, 128); x += 8; }
            d.add_point(end, 128);
            let c = d.candidates();
            println!("{label:10} end {end}: {:?}", &c[..c.len().min(5)]);
            if label == "chosen" { assert_eq!(c.first().map(String::as_str), Some("سلام"), "end {end}"); }
        }
    }
}
