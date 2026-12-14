//! Swipe quality in extra user clicks (0 if first, 1 if among the 3 shown, else word length + 1), over the exported
//! swipes (5 modes x 200 frequent + 500 rarer words). Set SWIPE_PARITY_DIR; prints a table, asserts nothing.
use mirza_swipe_core::{Decoder, Key, Tuning, Word};
use std::collections::HashMap;
use std::{env, fs};

struct Fixture {
    keys: Vec<Key>,
    chars: HashMap<u16, usize>,
    fold: HashMap<u16, u16>,
    cfg: Vec<f64>,
    words: Vec<(String, i32)>,
    swipes: Vec<Vec<(i32, i32)>>,
    truth: Vec<(String, String)>,
}

fn load(dir: &str) -> Fixture {
    let read = |n: &str| fs::read_to_string(format!("{dir}/{n}")).unwrap();
    let keys = read("keys.tsv").lines().map(|l| {
        let f: Vec<i32> = l.split('\t').map(|v| v.parse().unwrap()).collect();
        Key { x: f[0], y: f[1], width: f[2], height: f[3], edge_left: f[4] == 1, edge_right: f[5] == 1, edge_top: f[6] == 1, edge_bottom: f[7] == 1 }
    }).collect();
    let pair = |t: String| -> Vec<(u16, u32)> { t.lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.parse().unwrap(), b.parse().unwrap()) }).collect() };
    let chars = pair(read("chars.tsv")).into_iter().map(|(a, b)| (a, b as usize)).collect();
    let fold = pair(read("fold.tsv")).into_iter().map(|(a, b)| (a, b as u16)).collect();
    let cfg = read("config.tsv").lines().map(|v| v.parse().unwrap()).collect();
    let words = read("words.tsv").lines().filter(|l| !l.is_empty()).map(|l| { let (w, f) = l.rsplit_once('\t').unwrap(); (w.to_string(), f.parse().unwrap()) }).collect();
    let swipes = read("swipes.tsv").lines().map(|l| l.split(' ').filter(|p| !p.is_empty()).map(|p| { let (x, y) = p.split_once(',').unwrap(); (x.parse().unwrap(), y.parse().unwrap()) }).collect()).collect();
    let truth = read("truth.tsv").lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.to_string(), b.to_string()) }).collect();
    Fixture { keys, chars, fold, cfg, words, swipes, truth }
}

fn evaluate(f: &Fixture, tuning: Tuning) -> Vec<(String, [f64; 4])> {
    let mut d = Decoder::new(f.cfg[0], f.cfg[1] as usize, f.cfg[2] as i32, f.cfg[3] as i32, f.keys.clone(), f.chars.clone(), f.fold.clone(), tuning);
    d.set_words(f.words.iter().map(|(w, fr)| Word { chars: w.encode_utf16().collect(), frequency: *fr }).collect());
    // per mode: [top1 freq %, top1 rarer %, clicks freq, clicks rarer]; the first 200 swipes of each mode are the frequent words
    let mut out: Vec<(String, [f64; 4])> = Vec::new();
    let mut idx_in_mode = 0usize;
    let mut last = String::new();
    let (mut t1, mut cl, mut n) = ([0.0f64; 2], [0.0f64; 2], [0.0f64; 2]);
    let flush = |out: &mut Vec<(String, [f64; 4])>, label: &str, t1: [f64; 2], cl: [f64; 2], n: [f64; 2]| {
        if !label.is_empty() { out.push((label.to_string(), [100.0 * t1[0] / n[0], 100.0 * t1[1] / n[1], cl[0] / n[0], cl[1] / n[1]])); }
    };
    for (pts, (label, word)) in f.swipes.iter().zip(f.truth.iter()) {
        if *label != last {
            flush(&mut out, &last, t1, cl, n);
            last = label.clone();
            idx_in_mode = 0;
            t1 = [0.0; 2]; cl = [0.0; 2]; n = [0.0; 2];
        }
        let g = if idx_in_mode < 200 { 0 } else { 1 };
        idx_in_mode += 1;
        d.clear_gesture();
        for &(x, y) in pts { d.add_point(x, y); }
        let cands = d.candidates();
        let rank = cands.iter().position(|c| c == word);
        n[g] += 1.0;
        if rank == Some(0) { t1[g] += 1.0; }
        cl[g] += match rank { Some(0) => 0.0, Some(r) if r < 3 => 1.0, _ => word.chars().count() as f64 + 1.0 };
    }
    flush(&mut out, &last, t1, cl, n);
    out
}

#[test]
fn clicks_table() {
    let Ok(dir) = env::var("SWIPE_PARITY_DIR") else { return };
    let f = load(&dir);
    let base = Tuning { coverage_factor: f.cfg[4], coverage_tolerance: f.cfg[5], shape_factor: f.cfg[6], shape_free: f.cfg[7], shape_pool: f.cfg[8] as usize, ..Tuning::default() };
    let grid: Vec<(String, Tuning)> = {
        let mut g = vec![("java-equivalent".to_string(), base)];
        for skip in [60.0] {
            g.push((format!("skip {skip}"), Tuning { skip_corner_penalty: skip, ..base }));
            g.push((format!("skip {skip} pool 32"), Tuning { skip_corner_penalty: skip, shape_pool: 32, ..base }));
            for lp in [320.0, 640.0] {
                g.push((format!("skip {skip} logprior {lp}"), Tuning { skip_corner_penalty: skip, log_prior: lp, ..base }));
            }
        }
        for lp in [640.0, 1280.0] {
            g.push((format!("logprior {lp}"), Tuning { log_prior: lp, ..base }));
        }
        g
    };
    for (name, t) in grid {
        eprintln!("== {name}");
        eprintln!("   {:10} {:>9} {:>9} {:>9} {:>9}", "mode", "top1 f%", "top1 r%", "clicks f", "clicks r");
        let start = std::time::Instant::now();
        let rows = evaluate(&f, t);
        eprintln!("   ({:.2} ms per swipe)", start.elapsed().as_secs_f64() * 1000.0 / 3500.0);
        let (mut cf, mut cr) = (0.0, 0.0);
        for (label, v) in &rows {
            eprintln!("   {:10} {:9.1} {:9.1} {:9.2} {:9.2}", label, v[0], v[1], v[2], v[3]);
            cf += v[2]; cr += v[3];
        }
        eprintln!("   {:10} {:>9} {:>9} {:9.2} {:9.2}", "SUM", "", "", cf, cr);
    }
}
