//! Where the right word sits in the decoder's list (card «swipe reliability, theory», 21 Dec 2026). With the shipped
//! tuning and a long list (128), the rank of the swiped word on the exported swipes (5 modes x 200 frequent + 500 rarer
//! words): first, in the 3 shown, in the 8 the next-word model reorders, in 64, in 128, or not found at all. A word
//! found but not first can be fixed by a better ranking (model, timing); a word not found needs a better candidate
//! search. Set SWIPE_PARITY_DIR; prints a table, asserts nothing.
use mirza_swipe_core::{Decoder, Key, Tuning, Word};
use std::collections::HashMap;
use std::{env, fs};

const CUTS: [usize; 5] = [1, 3, 8, 64, 128];

#[test]
fn rank_table() {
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
    let words: Vec<(String, i32)> = read("words.tsv").lines().filter(|l| !l.is_empty()).map(|l| { let (w, f) = l.rsplit_once('\t').unwrap(); (w.to_string(), f.parse().unwrap()) }).collect();
    let swipes: Vec<Vec<(i32, i32)>> = read("swipes.tsv").lines().map(|l| l.split(' ').filter(|p| !p.is_empty()).map(|p| { let (x, y) = p.split_once(',').unwrap(); (x.parse().unwrap(), y.parse().unwrap()) }).collect()).collect();
    let truth: Vec<(String, String)> = read("truth.tsv").lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.to_string(), b.to_string()) }).collect();
    let known: std::collections::HashSet<&str> = words.iter().map(|(w, _)| w.as_str()).collect();

    // Shipped tuning (MirzaSwipeRanking.install): coverage 8 / 1.5, shape 16 / 0.2, skip corner 60, log prior 640.
    let shipped = Tuning { coverage_factor: 8.0, coverage_tolerance: 1.5, shape_factor: 16.0, shape_free: 0.2, shape_pool: 128, skip_corner_penalty: 60.0, log_prior: 640.0, skip_only_longer: false };
    for (name, t, list) in [("shipped, list 128", shipped, 128usize), ("shipped, pool 256, list 256", Tuning { shape_pool: 256, ..shipped }, 256)] {
        let mut d = Decoder::new(cfg[0], list, cfg[2] as i32, cfg[3] as i32, keys.clone(), chars.clone(), fold.clone(), t);
        d.set_words(words.iter().map(|(w, fr)| Word { chars: w.encode_utf16().collect(), frequency: *fr }).collect());
        eprintln!("== {name}");
        eprintln!("   {:10} {:>5} {:>6} {:>6} {:>6} {:>6} {:>6} {:>7}", "mode", "n", "top1", "top3", "top8", "top64", "top128", "missing");
        let mut rows: Vec<(String, [usize; 7])> = Vec::new(); // n, cuts..., missing
        for (pts, (label, word)) in swipes.iter().zip(truth.iter()) {
            if !known.contains(word.as_str()) { continue; }
            if rows.last().map(|r| &r.0 != label).unwrap_or(true) { rows.push((label.clone(), [0; 7])); }
            d.clear_gesture();
            for &(x, y) in pts { d.add_point(x, y); }
            let rank = d.candidates().iter().position(|c| c == word);
            let r = &mut rows.last_mut().unwrap().1;
            r[0] += 1;
            match rank {
                Some(k) => for (i, &c) in CUTS.iter().enumerate() { if k < c { r[1 + i] += 1; } },
                None => r[6] += 1,
            }
        }
        let mut sum = [0usize; 7];
        for (label, r) in &rows {
            let p = |v: usize| 100.0 * v as f64 / r[0] as f64;
            eprintln!("   {:10} {:5} {:6.1} {:6.1} {:6.1} {:6.1} {:6.1} {:7.1}", label, r[0], p(r[1]), p(r[2]), p(r[3]), p(r[4]), p(r[5]), p(r[6]));
            for i in 0..7 { sum[i] += r[i]; }
        }
        let p = |v: usize| 100.0 * v as f64 / sum[0] as f64;
        eprintln!("   {:10} {:5} {:6.1} {:6.1} {:6.1} {:6.1} {:6.1} {:7.1}", "ALL", sum[0], p(sum[1]), p(sum[2]), p(sum[3]), p(sum[4]), p(sum[5]), p(sum[6]));
    }
}
