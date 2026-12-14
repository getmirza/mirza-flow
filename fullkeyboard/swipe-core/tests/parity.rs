//! Replays the swipes the Java decoder answered (SwipeParityExportTest) and compares candidates and weights.
//! Set SWIPE_PARITY_DIR to mirza/build/swipe-parity; without it the test is skipped.
use mirza_swipe_core::{Decoder, Key, Tuning, Word};
use std::collections::HashMap;
use std::{env, fs};

#[test]
fn rust_matches_java() {
    let Ok(dir) = env::var("SWIPE_PARITY_DIR") else {
        eprintln!("SWIPE_PARITY_DIR not set: skipped");
        return;
    };
    let read = |n: &str| fs::read_to_string(format!("{dir}/{n}")).unwrap();
    let keys: Vec<Key> = read("keys.tsv")
        .lines()
        .map(|l| {
            let f: Vec<i32> = l.split('\t').map(|v| v.parse().unwrap()).collect();
            Key { x: f[0], y: f[1], width: f[2], height: f[3], edge_left: f[4] == 1, edge_right: f[5] == 1, edge_top: f[6] == 1, edge_bottom: f[7] == 1 }
        })
        .collect();
    let chars: HashMap<u16, usize> = read("chars.tsv").lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.parse().unwrap(), b.parse().unwrap()) }).collect();
    let fold: HashMap<u16, u16> = read("fold.tsv").lines().map(|l| { let (a, b) = l.split_once('\t').unwrap(); (a.parse().unwrap(), b.parse().unwrap()) }).collect();
    let cfg: Vec<f64> = read("config.tsv").lines().map(|v| v.parse().unwrap()).collect();
    let tuning = Tuning { coverage_factor: cfg[4], coverage_tolerance: cfg[5], shape_factor: cfg[6], shape_free: cfg[7], shape_pool: cfg[8] as usize, ..Tuning::default() };
    let mut d = Decoder::new(cfg[0], cfg[1] as usize, cfg[2] as i32, cfg[3] as i32, keys, chars, fold, tuning);
    d.set_words(
        read("words.tsv")
            .lines()
            .filter(|l| !l.is_empty())
            .map(|l| { let (w, f) = l.rsplit_once('\t').unwrap(); Word { chars: w.encode_utf16().collect(), frequency: f.parse().unwrap() } })
            .collect(),
    );
    let swipes = read("swipes.tsv");
    let expected = read("expected.tsv");
    // Speed: the same swipes, decoder only, warm after one pass (as the Java side measures).
    let all: Vec<Vec<(i32, i32)>> = swipes.lines().map(|l| l.split(' ').filter(|p| !p.is_empty()).map(|p| { let (x, y) = p.split_once(',').unwrap(); (x.parse().unwrap(), y.parse().unwrap()) }).collect()).collect();
    let mut ms = 0.0;
    for _ in 0..3 {
        let start = std::time::Instant::now();
        for pts in &all {
            d.clear_gesture();
            for &(x, y) in pts { d.add_point(x, y); }
            let _ = d.candidates();
        }
        ms = start.elapsed().as_secs_f64() * 1000.0 / all.len() as f64;
    }
    eprintln!("rust ms per swipe: {ms:.3}");
    // Where the time goes: the same swipes with the reranking steps off, and with the skip tolerance on.
    let time = |d: &mut Decoder, t: Tuning| {
        d.set_tuning(t);
        let start = std::time::Instant::now();
        for pts in &all {
            d.clear_gesture();
            for &(x, y) in pts { d.add_point(x, y); }
            let _ = d.candidates();
        }
        start.elapsed().as_secs_f64() * 1000.0 / all.len() as f64
    };
    let no_rerank = time(&mut d, Tuning { coverage_factor: 0.0, shape_factor: 0.0, ..tuning });
    let fast = Tuning { skip_corner_penalty: 60.0, log_prior: 640.0, ..tuning };
    let skip = time(&mut d, fast);
    d.set_threads(1);
    let skip1 = time(&mut d, fast);
    eprintln!("rust ms per swipe without reranking {no_rerank:.3}; skip 60 + log prior 640: {skip:.3} on cores, {skip1:.3} on one");
    // The split over cores gives exactly the one-thread answer.
    let answers = |d: &mut Decoder| -> Vec<(Vec<String>, Vec<f64>)> {
        all.iter().take(700).map(|pts| {
            d.clear_gesture();
            for &(x, y) in pts { d.add_point(x, y); }
            let c = d.candidates();
            (c, d.weights().to_vec())
        }).collect()
    };
    let one = answers(&mut d);
    d.set_threads(4);
    assert!(one == answers(&mut d), "the split over cores changed the answer");
    d.set_tuning(tuning);
    let (mut top1_same, mut list_same, mut total, mut max_dw) = (0, 0, 0, 0.0f64);
    let mut first_bad: Vec<String> = Vec::new();
    for (sl, el) in swipes.lines().zip(expected.lines()) {
        d.clear_gesture();
        for p in sl.split(' ').filter(|p| !p.is_empty()) {
            let (x, y) = p.split_once(',').unwrap();
            d.add_point(x.parse().unwrap(), y.parse().unwrap());
        }
        let got = d.candidates();
        let exp: Vec<(&str, f64)> = el.split('\t').filter(|e| !e.is_empty()).map(|e| { let (w, x) = e.rsplit_once('|').unwrap(); (w, x.parse().unwrap()) }).collect();
        total += 1;
        if got.first().map(|s| s.as_str()) == exp.first().map(|e| e.0) { top1_same += 1; }
        if got.iter().map(|s| s.as_str()).eq(exp.iter().map(|e| e.0)) {
            list_same += 1;
            for (g, e) in d.weights().iter().zip(exp.iter()) { max_dw = max_dw.max((g - e.1).abs()); }
        } else if first_bad.len() < 5 {
            first_bad.push(format!("swipe {total}: java {:?} rust {:?}", exp.iter().take(3).map(|e| e.0).collect::<Vec<_>>(), got.iter().take(3).collect::<Vec<_>>()));
        }
    }
    eprintln!("swipes {total}, same top-1 {top1_same}, same full list {list_same}, max weight diff {max_dw:.9}");
    for b in &first_bad { eprintln!("{b}"); }
    assert_eq!(top1_same, total, "top-1 differs from the Java decoder");
}
