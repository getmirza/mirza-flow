//! Port of `GestureTypingDetector` (AnySoftKeyboard fork, Mirza). Same arithmetic, same constants, same candidate
//! order; the Java class stays the reference until the parity bench passes on every word of the test lists.
//!
//! Differences on purpose: no Rx loading state (the caller builds the decoder with its words), keys come in as plain
//! rectangles, and word/key lookup is by UTF-16 code unit like the Java `char`.

use std::collections::HashMap;

#[cfg(feature = "jni")]
mod bridge;

const CURVATURE_THRESHOLD: f64 = 170.0 * std::f64::consts::PI / 180.0;
const CURVATURE_NEIGHBORHOOD: usize = 1;
const MINIMUM_DISTANCE_FILTER: f64 = 1_000_000.0;
const DIRECTION_PENALTY_FACTOR: f64 = 1.0;
const PROXIMITY_PENALTY_FACTOR: f64 = 0.000667;
const END_PROXIMITY_PENALTY_FACTOR: f64 = 0.000333;
const END_DIST_THRESHOLD_MULTIPLIER: i64 = 25;
const SHAPE_POINTS: usize = 32;
const MAX_GESTURE_LENGTH: usize = 1024;
const ZWNJ: u16 = 0x200C;
const NO_KEY: u16 = u16::MAX;

/// The tunables the Java class keeps as `sMirza*` statics.
#[derive(Clone, Copy, Debug)]
pub struct Tuning {
    pub coverage_factor: f64,
    pub coverage_tolerance: f64,
    pub shape_factor: f64,
    pub shape_free: f64,
    pub shape_pool: usize,
    /// 0 = off (exact Java behaviour). Above 0: corners of the word the finger skipped cost this many px each, found by
    /// aligning the two corner lists (a word may have more corners than the path).
    pub skip_corner_penalty: f64,
    /// 0 = off. Above 0: the frequency bonus is `log_prior * ln(1 + frequency)` (a log prior, the MAP term) instead of the
    /// linear `frequency_factor * frequency`.
    pub log_prior: f64,
    /// With `skip_corner_penalty`: align only words with more corners than the path (the ones the Java rule rejects);
    /// the rest keep the Java distance. Much cheaper.
    pub skip_only_longer: bool,
}

impl Default for Tuning {
    fn default() -> Self {
        Tuning { coverage_factor: 0.0, coverage_tolerance: 1.0, shape_factor: 0.0, shape_free: 0.35, shape_pool: 128, skip_corner_penalty: 0.0, log_prior: 0.0, skip_only_longer: false }
    }
}

#[derive(Clone, Copy, Debug, Default)]
pub struct Key {
    pub x: i32,
    pub y: i32,
    pub width: i32,
    pub height: i32,
    pub edge_left: bool,
    pub edge_right: bool,
    pub edge_top: bool,
    pub edge_bottom: bool,
}

impl Key {
    pub fn center_x(&self) -> i32 {
        self.x + self.width / 2
    }
    pub fn center_y(&self) -> i32 {
        self.y + self.height / 2
    }
    /// `Keyboard.Key.isInside`.
    pub fn is_inside(&self, x: i32, y: i32) -> bool {
        (x >= self.x || (self.edge_left && x <= self.x + self.width))
            && (x < self.x + self.width || (self.edge_right && x >= self.x))
            && (y >= self.y || (self.edge_top && y <= self.y + self.height))
            && (y < self.y + self.height || (self.edge_bottom && y >= self.y))
    }
    /// `Keyboard.Key.squaredDistanceFrom`.
    pub fn squared_distance_from(&self, x: i32, y: i32) -> i32 {
        let cx = if x < self.x { self.x } else if x > self.x + self.width { self.x + self.width } else { x };
        let cy = if y < self.y { self.y } else if y > self.y + self.height { self.y + self.height } else { y };
        let dx = cx - x;
        let dy = cy - y;
        dx * dx + dy * dy
    }
    fn smaller_side(&self) -> f64 {
        self.width.min(self.height) as f64
    }
}

pub struct Word {
    pub chars: Vec<u16>,
    pub frequency: i32,
}

struct IndexedWord {
    word: usize,
    corners: Vec<i16>,
    /// The key of the word's last letter (found once here, not on every swipe).
    end_key: Option<usize>,
}

pub struct Decoder {
    frequency_factor: f64,
    max_suggestions: usize,
    min_point_distance_squared: i32,
    start_threshold_squared: i32,
    tuning: Tuning,
    keys: Vec<Key>,
    /// Key indices by row then column: the fixed order the Java bench gives its start-key map (ties between equal words).
    key_order: Vec<usize>,
    /// Key index by UTF-16 unit (NO_KEY: none), a direct table instead of a hash map (lookups are the hot path).
    key_tab: Vec<u16>,
    /// `Dictionary.toLowerCase` (the base letter; default: the lower case) and the lower case, by UTF-16 unit.
    base_tab: Vec<u16>,
    lower_tab: Vec<u16>,
    words: Vec<Word>,
    indexed: Vec<IndexedWord>,
    by_start_key: Vec<Vec<usize>>, // key index -> indices into `indexed`
    xs: Vec<i32>,
    ys: Vec<i32>,
    candidates: Vec<usize>, // indices into `words`
    /// Cores used for the costly alignment (1 = this thread only).
    threads: usize,
    weights: Vec<f64>,
}

fn lower(c: u16) -> u16 {
    char::from_u32(c as u32)
        .and_then(|ch| {
            let mut it = ch.to_lowercase();
            let first = it.next()?;
            if it.next().is_some() { None } else { Some(first as u32) }
        })
        .filter(|&u| u <= 0xFFFF)
        .map(|u| u as u16)
        .unwrap_or(c)
}

impl Decoder {
    pub fn new(
        frequency_factor: f64,
        max_suggestions: usize,
        min_point_distance: i32,
        start_key_proximity_threshold: i32,
        keys: Vec<Key>,
        key_by_char: HashMap<u16, usize>,
        fold: HashMap<u16, u16>,
        tuning: Tuning,
    ) -> Self {
        let n = keys.len();
        let lower_tab: Vec<u16> = (0..=u16::MAX).map(lower).collect();
        let base_tab: Vec<u16> = (0..=u16::MAX).map(|c| *fold.get(&c).unwrap_or(&lower_tab[c as usize])).collect();
        let mut key_tab = vec![NO_KEY; 1 << 16];
        for (&c, &k) in &key_by_char {
            if k < n && k < NO_KEY as usize {
                key_tab[c as usize] = k as u16;
            }
        }
        let mut key_order: Vec<usize> = (0..n).collect();
        key_order.sort_by_key(|&i| (keys[i].y, keys[i].x));
        Decoder {
            frequency_factor,
            max_suggestions,
            min_point_distance_squared: min_point_distance * min_point_distance,
            start_threshold_squared: start_key_proximity_threshold * start_key_proximity_threshold,
            tuning,
            keys,
            key_order,
            key_tab,
            base_tab,
            lower_tab,
            words: Vec::new(),
            indexed: Vec::new(),
            by_start_key: vec![Vec::new(); n],
            xs: Vec::with_capacity(MAX_GESTURE_LENGTH),
            ys: Vec::with_capacity(MAX_GESTURE_LENGTH),
            candidates: Vec::new(),
            weights: Vec::new(),
            threads: std::thread::available_parallelism().map(|n| n.get().min(4)).unwrap_or(1),
        }
    }

    /// Cores for the costly alignment (at least 1).
    pub fn set_threads(&mut self, threads: usize) {
        self.threads = threads.max(1);
    }

    pub fn set_tuning(&mut self, tuning: Tuning) {
        self.tuning = tuning;
    }

    fn base(&self, c: u16) -> u16 {
        self.base_tab[c as usize]
    }

    fn lower(&self, c: u16) -> u16 {
        self.lower_tab[c as usize]
    }

    fn key_of(&self, c: u16) -> Option<usize> {
        let k = self.key_tab[c as usize];
        if k == NO_KEY { None } else { Some(k as usize) }
    }

    fn key_for(&self, c: u16) -> Option<usize> {
        let l = self.lower(c);
        self.key_of(l).or_else(|| self.key_of(self.base(l)))
    }

    /// `generatePath` and the start-key index of `generateCornersInBackground`.
    pub fn set_words(&mut self, words: Vec<Word>) {
        self.indexed.clear();
        for v in &mut self.by_start_key {
            v.clear();
        }
        self.words = words;
        let mut xs: Vec<i32> = Vec::new();
        let mut ys: Vec<i32> = Vec::new();
        for wi in 0..self.words.len() {
            xs.clear();
            ys.clear();
            let mut last_letter: u16 = 0;
            for &raw in &self.words[wi].chars {
                if raw == ZWNJ {
                    continue;
                }
                let c = self.lower(raw);
                if last_letter == c {
                    continue;
                }
                let key = match self.key_of(c).or_else(|| self.key_of(self.base(c))) {
                    Some(k) => k,
                    None => continue,
                };
                last_letter = c;
                xs.push(self.keys[key].center_x());
                ys.push(self.keys[key].center_y());
            }
            let corners = path_corners(&xs, &ys);
            let idx = self.indexed.len();
            if let Some(&first) = self.words[wi].chars.first() {
                if let Some(sk) = self.key_of(self.base(self.lower(first))) {
                    self.by_start_key[sk].push(idx);
                }
            }
            let end_key = self.words[wi].chars.last().and_then(|&last| self.key_of(self.base(self.lower(last))));
            self.indexed.push(IndexedWord { word: wi, corners, end_key });
        }
    }

    pub fn add_point(&mut self, x: i32, y: i32) -> i32 {
        let mut distance = 0;
        if let (Some(&px), Some(&py)) = (self.xs.last(), self.ys.last()) {
            let dx = px - x;
            let dy = py - y;
            distance = dx * dx + dy * dy;
            if distance <= self.min_point_distance_squared {
                return 0;
            }
        }
        if self.xs.len() == MAX_GESTURE_LENGTH {
            return distance; // Java discards the point and still returns the distance
        }
        self.xs.push(x);
        self.ys.push(y);
        distance
    }

    pub fn clear_gesture(&mut self) {
        self.xs.clear();
        self.ys.clear();
    }

    pub fn weights(&self) -> &[f64] {
        &self.weights
    }

    pub fn candidates(&mut self) -> Vec<String> {
        self.compute();
        self.candidates.iter().map(|&w| String::from_utf16_lossy(&self.words[w].chars)).collect()
    }

    fn compute(&mut self) {
        self.candidates.clear();
        self.weights.clear();
        let corners = path_corners(&self.xs, &self.ys);
        if corners.len() < 2 {
            return;
        }
        let (gsx, gsy) = (corners[0] as i32, corners[1] as i32);
        let (gex, gey) = (corners[corners.len() - 2] as i32, corners[corners.len() - 1] as i32);
        let start_key = self.keys.iter().position(|k| k.is_inside(gsx, gsy));
        let t = self.tuning;
        let pool = if t.shape_factor > 0.0 { self.max_suggestions.max(t.shape_pool) } else { self.max_suggestions };

        // The words to weigh, in the order the Java decoder visits them (ties keep this order), with their start penalty.
        let mut todo: Vec<(usize, f64)> = Vec::new();
        for &ki in &self.key_order {
            if self.by_start_key[ki].is_empty() {
                continue;
            }
            let mut prox = 0.0;
            if Some(ki) != start_key {
                let d2 = self.keys[ki].squared_distance_from(gsx, gsy);
                if d2 > self.start_threshold_squared {
                    continue;
                }
                prox = d2 as f64 * PROXIMITY_PENALTY_FACTOR;
            }
            todo.extend(self.by_start_key[ki].iter().map(|&iw| (iw, prox)));
        }
        // Split over a few cores when the costly alignment is on. Each part keeps its own best `pool` (its cut-off is
        // never tighter than the single-thread one, so no word that belongs in the result is dropped) and the merge
        // sorts by (weight, visit order): the same list as one thread.
        let threads = if t.skip_corner_penalty > 0.0 && todo.len() > 2048 { self.threads } else { 1 };
        let ends = (gex, gey);
        let mut best: Vec<(f64, usize, usize)> = if threads <= 1 {
            self.weigh(&todo, 0, &corners, ends, pool)
        } else {
            let chunk = todo.len().div_ceil(threads);
            let this = &*self;
            let corners = &corners;
            std::thread::scope(|sc| {
                let parts: Vec<_> = todo
                    .chunks(chunk)
                    .enumerate()
                    .map(|(c, part)| sc.spawn(move || this.weigh(part, c * chunk, corners, ends, pool)))
                    .collect();
                let mut all = Vec::new();
                for p in parts {
                    all.extend(p.join().unwrap_or_default());
                }
                all
            })
        };
        best.sort_by(|a, b| a.0.partial_cmp(&b.0).unwrap_or(std::cmp::Ordering::Equal).then(a.1.cmp(&b.1)));
        best.truncate(pool);
        self.weights = best.iter().map(|b| b.0).collect();
        self.candidates = best.iter().map(|b| b.2).collect();

        if t.coverage_factor > 0.0 && self.candidates.len() > 1 {
            self.rerank(|d, w| t.coverage_factor * d.coverage_distance(w));
        }
        if t.shape_factor > 0.0 && self.candidates.len() > 1 {
            if let Some(user) = resample(&self.xs, &self.ys, self.xs.len()) {
                let f = t.shape_factor;
                self.rerank(|d, w| f * d.shape_distance(&user, w));
            }
        }
        self.candidates.truncate(self.max_suggestions);
        self.weights.truncate(self.max_suggestions);
    }

    /// The best `pool` of `todo` as (weight, visit order, word), best first; `first` is the visit order of todo[0].
    fn weigh(&self, todo: &[(usize, f64)], first: usize, corners: &[i16], (gex, gey): (i32, i32), pool: usize) -> Vec<(f64, usize, usize)> {
        let t = self.tuning;
        let mut weights: Vec<f64> = Vec::with_capacity(pool + 1);
        let mut out: Vec<(f64, usize, usize)> = Vec::with_capacity(pool + 1);
        for (n, &(iw, prox)) in todo.iter().enumerate() {
            let entry = &self.indexed[iw];
            let word = &self.words[entry.word];
            let mut end_prox = 0.0;
            if let Some(ek) = entry.end_key {
                let e2 = self.keys[ek].squared_distance_from(gex, gey) as i64;
                if e2 > self.start_threshold_squared as i64 * END_DIST_THRESHOLD_MULTIPLIER {
                    continue;
                }
                end_prox = e2 as f64 * END_PROXIMITY_PENALTY_FACTOR;
            }
            let bonus = if t.log_prior > 0.0 { t.log_prior * (1.0 + word.frequency.max(0) as f64).ln() } else { self.frequency_factor * word.frequency as f64 };
            let fail_fast = if weights.len() >= pool {
                MINIMUM_DISTANCE_FILTER.min(weights[pool - 1] + bonus - prox - end_prox)
            } else {
                MINIMUM_DISTANCE_FILTER
            };
            let d = if t.skip_corner_penalty > 0.0 && (!t.skip_only_longer || entry.corners.len() > corners.len()) {
                distance_aligned(corners, &entry.corners, fail_fast, t.skip_corner_penalty)
            } else {
                distance_between(corners, &entry.corners, fail_fast)
            };
            if d > MINIMUM_DISTANCE_FILTER {
                continue;
            }
            let weight = d - bonus + prox + end_prox;
            let mut at = 0;
            while at < weights.len() && weights[at] <= weight {
                at += 1;
            }
            if at < pool {
                weights.insert(at, weight);
                out.insert(at, (weight, first + n, entry.word));
                if weights.len() > pool {
                    weights.pop();
                    out.pop();
                }
            }
        }
        out
    }

    /// Adds `extra(word)` to each weight and sorts again (stable), like `rankByCoverage` and `rankByShape`.
    fn rerank<F: Fn(&Decoder, usize) -> f64>(&mut self, extra: F) {
        let n = self.candidates.len();
        let w: Vec<f64> = (0..n).map(|i| self.weights[i] + extra(self, self.candidates[i])).collect();
        let mut order: Vec<usize> = (0..n).collect();
        order.sort_by(|&a, &b| w[a].partial_cmp(&w[b]).unwrap_or(std::cmp::Ordering::Equal));
        let c: Vec<usize> = order.iter().map(|&i| self.candidates[i]).collect();
        self.weights = order.iter().map(|&i| w[i]).collect();
        self.candidates = c;
    }

    /// Distinct keys of a word in order (no ZWNJ, no repeats, unknown letters skipped).
    fn word_keys(&self, word: usize) -> Vec<usize> {
        let mut out = Vec::new();
        let mut last = None;
        for &ch in &self.words[word].chars {
            if ch == ZWNJ {
                continue;
            }
            let Some(k) = self.key_for(ch) else { continue };
            if Some(k) == last {
                continue;
            }
            last = Some(k);
            out.push(k);
        }
        out
    }

    fn shape_distance(&self, user: &[f64], word: usize) -> f64 {
        let ks = self.word_keys(word);
        if ks.len() < 2 {
            return 0.0;
        }
        let xs: Vec<i32> = ks.iter().map(|&k| self.keys[k].center_x()).collect();
        let ys: Vec<i32> = ks.iter().map(|&k| self.keys[k].center_y()).collect();
        let Some(ideal) = resample(&xs, &ys, xs.len()) else { return 0.0 };
        let key_size = self.keys[*ks.last().unwrap()].smaller_side();
        let free = self.tuning.shape_free * key_size;
        let mut total = 0.0;
        for i in 0..SHAPE_POINTS {
            let dx = user[2 * i] - ideal[2 * i];
            let dy = user[2 * i + 1] - ideal[2 * i + 1];
            total += ((dx * dx + dy * dy).sqrt() - free).max(0.0);
        }
        total / SHAPE_POINTS as f64
    }

    fn coverage_distance(&self, word: usize) -> f64 {
        let count = self.xs.len();
        if count == 0 {
            return 0.0;
        }
        let mut total = 0.0;
        let mut from = 0;
        for k in self.word_keys(word) {
            let key = &self.keys[k];
            let (kx, ky) = (key.center_x() as i64, key.center_y() as i64);
            let free = self.tuning.coverage_tolerance * key.smaller_side() / 2.0;
            let free_sq = free * free;
            let mut best = i64::MAX;
            let mut hit: Option<usize> = None;
            for i in from..count {
                let dx = self.xs[i] as i64 - kx;
                let dy = self.ys[i] as i64 - ky;
                let d = dx * dx + dy * dy;
                if (d as f64) <= free_sq {
                    hit = Some(i);
                    break;
                }
                if d < best {
                    best = d;
                }
            }
            match hit {
                Some(i) => from = i,
                None => total += (best as f64).sqrt() - free,
            }
        }
        total
    }
}

fn path_corners(xs: &[i32], ys: &[i32]) -> Vec<i16> {
    let n = xs.len();
    let mut out: Vec<i16> = Vec::new();
    if n > 0 {
        out.push(xs[0] as i16);
        out.push(ys[0] as i16);
    }
    for i in 1..n.saturating_sub(1) {
        if has_enough_curvature(xs, ys, i) {
            out.push(xs[i] as i16);
            out.push(ys[i] as i16);
        }
    }
    if n > 1 {
        out.push(xs[n - 1] as i16);
        out.push(ys[n - 1] as i16);
    }
    out
}

pub fn has_enough_curvature(xs: &[i32], ys: &[i32], mid: usize) -> bool {
    let s = mid - CURVATURE_NEIGHBORHOOD;
    let e = mid + CURVATURE_NEIGHBORHOOD;
    arc_between(xs[s], ys[s], xs[mid], ys[mid], xs[e], ys[e]) <= CURVATURE_THRESHOLD
}

fn arc_between(sx: i32, sy: i32, mx: i32, my: i32, ex: i32, ey: i32) -> f64 {
    let (fx, fy) = (sx - mx, sy - my);
    let first = ((fx * fx + fy * fy) as f64).sqrt();
    let (gx, gy) = (ex - mx, ey - my);
    let second = ((gx * gx + gy * gy) as f64).sqrt();
    let dot = (fx * gx + fy * gy) as f64;
    (dot / first / second).acos() // NaN (zero-length side) compares false, as in Java
}

fn dist(x1: f64, y1: f64, x2: f64, y2: f64) -> f64 {
    ((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1)).sqrt()
}

fn direction_multiplier(gx: f64, gy: f64, wx: f64, wy: f64) -> f64 {
    1.0 + DIRECTION_PENALTY_FACTOR * (1.0 - cosine(gx, gy, wx, wy))
}

pub fn cosine(v1x: f64, v1y: f64, v2x: f64, v2y: f64) -> f64 {
    let m1 = v1x * v1x + v1y * v1y;
    let m2 = v2x * v2x + v2y * v2y;
    if m1 == 0.0 || m2 == 0.0 {
        return 1.0;
    }
    ((v1x * v2x + v1y * v2y) / (m1 * m2).sqrt()).clamp(-1.0, 1.0)
}

/// `calculateDistanceBetweenUserPathAndWord`; `f64::MAX` stands for Java's `Double.MAX_VALUE`.
pub fn distance_between(user: &[i16], word: &[i16], max_distance: f64) -> f64 {
    if user.len() < 2 || word.is_empty() {
        return f64::MAX;
    }
    if word.len() > user.len() {
        return f64::MAX;
    }
    let mut cum = 0.0;
    let mut wi = 0usize;
    let (mut last_gx, mut last_gy, mut has_last) = (0.0, 0.0, false);
    let mut ui = 0usize;
    while ui < user.len() {
        let ux = user[ui] as f64;
        let uy = user[ui + 1] as f64;
        let mut wx = word[wi] as f64;
        let mut wy = word[wi + 1] as f64;
        let mut d = dist(ux, uy, wx, wy);
        if wi < word.len() - 2 {
            let nx = word[wi + 2] as f64;
            let ny = word[wi + 3] as f64;
            let dn = dist(ux, uy, nx, ny);
            if dn < d {
                wi += 2;
                d = dn;
                wx = nx;
                wy = ny;
            }
        }
        let mut mult = 1.0;
        if ui >= 2 && wi >= 2 {
            let gx = ux - user[ui - 2] as f64;
            let gy = uy - user[ui - 1] as f64;
            let ax = wx - word[wi - 2] as f64;
            let ay = wy - word[wi - 1] as f64;
            mult = direction_multiplier(gx, gy, ax, ay);
            last_gx = gx;
            last_gy = gy;
            has_last = true;
        }
        cum += d * mult;
        if cum > max_distance {
            return f64::MAX;
        }
        ui += 2;
    }
    let lux = user[user.len() - 2] as f64;
    let luy = user[user.len() - 1] as f64;
    while wi < word.len() {
        let wx = word[wi] as f64;
        let wy = word[wi + 1] as f64;
        let d = dist(lux, luy, wx, wy);
        let mut mult = 1.0;
        if has_last && wi >= 2 {
            let ax = wx - word[wi - 2] as f64;
            let ay = wy - word[wi - 1] as f64;
            mult = direction_multiplier(last_gx, last_gy, ax, ay);
        }
        cum += d * mult;
        if cum > max_distance {
            return f64::MAX;
        }
        wi += 2;
    }
    cum
}

/// Like [`distance_between`] but a word corner the finger skipped may stay unmatched at `skip` px, and an extra finger
/// corner (a wobble) costs its distance to the word corner it sits next to. Corner lists are aligned by dynamic
/// programming; a matched pair is weighed by the direction of the two segments that end in it, as in the original.
pub fn distance_aligned(user: &[i16], word: &[i16], max_distance: f64, skip: f64) -> f64 {
    let (n, m) = (user.len() / 2, word.len() / 2);
    if n < 1 || m == 0 || user.len() < 2 {
        return f64::MAX;
    }
    const INF: f64 = f64::MAX;
    // cost[i][j]: user corners 0..i against word corners 0..j, the last user corner matched to word corner j-1.
    let ux = |i: usize| user[2 * i] as f64;
    let uy = |i: usize| user[2 * i + 1] as f64;
    let wx = |j: usize| word[2 * j] as f64;
    let wy = |j: usize| word[2 * j + 1] as f64;
    let mult = |i: usize, j: usize| {
        if i >= 1 && j >= 1 {
            direction_multiplier(ux(i) - ux(i - 1), uy(i) - uy(i - 1), wx(j) - wx(j - 1), wy(j) - wy(j - 1))
        } else {
            1.0
        }
    };
    // Two rows on the stack for usual words (no allocation per word); long ones fall back to the heap.
    const STACK: usize = 64;
    let mut stack = [INF; 2 * STACK];
    let mut heap = Vec::new();
    let buf: &mut [f64] = if m + 1 <= STACK {
        &mut stack[..2 * (m + 1)]
    } else {
        heap.resize(2 * (m + 1), INF);
        &mut heap
    };
    let (mut prev, mut cur) = buf.split_at_mut(m + 1);
    // the first user corner is matched to some word corner j (earlier ones skipped)
    let mut row_min = INF;
    for j in 1..=m {
        prev[j] = (j as f64 - 1.0) * skip + dist(ux(0), uy(0), wx(j - 1), wy(j - 1));
        row_min = row_min.min(prev[j]);
    }
    if row_min > max_distance {
        return f64::MAX; // every cost only grows from here
    }
    for i in 1..n {
        cur[0] = INF;
        row_min = INF;
        for j in 1..=m {
            let d = dist(ux(i), uy(i), wx(j - 1), wy(j - 1));
            let mut best = INF;
            // an extra user corner stays on the same word corner. On the way to the next word corner it costs only
            // how far it is from that stretch of the word's path: a hand never draws a long stroke straight, and a
            // wobble in its middle is far from both ends (owner's «سلام» along the middle row, 21 Dec 2026). The
            // point where the finger lifts is no wobble: it keeps the distance to the corner.
            if prev[j] < INF {
                let on_the_way = if j < m && i + 1 < n { d.min(segment_distance(ux(i), uy(i), wx(j - 1), wy(j - 1), wx(j), wy(j))) } else { d };
                best = prev[j] + on_the_way;
            }
            let diag = j >= 2 && prev[j - 1] < INF;
            let skipped = j >= 3 && prev[j - 2] < INF;
            if diag || skipped {
                let dm = d * mult(i, j - 1); // one direction weight for both moves into word corner j-1
                // diagonal: the next user corner is the next word corner
                if diag {
                    best = best.min(prev[j - 1] + dm);
                }
                // the finger skipped word corner j-2 (matched j-1 after j-2... one corner skipped)
                if skipped {
                    best = best.min(prev[j - 2] + skip + dm);
                }
            }
            cur[j] = best;
            row_min = row_min.min(best);
        }
        if row_min > max_distance {
            return f64::MAX;
        }
        std::mem::swap(&mut prev, &mut cur);
    }
    // trailing word corners the path never reached are skipped at `skip`, but a finger that ends on the last corner is best
    let mut best = INF;
    for j in 1..=m {
        if prev[j] < INF {
            best = best.min(prev[j] + (m - j) as f64 * skip);
        }
    }
    if best > max_distance { f64::MAX } else { best }
}

/// Distance from (px, py) to the segment (ax, ay)-(bx, by).
fn segment_distance(px: f64, py: f64, ax: f64, ay: f64, bx: f64, by: f64) -> f64 {
    let (vx, vy) = (bx - ax, by - ay);
    let len2 = vx * vx + vy * vy;
    let t = if len2 == 0.0 { 0.0 } else { (((px - ax) * vx + (py - ay) * vy) / len2).clamp(0.0, 1.0) };
    dist(px, py, ax + t * vx, ay + t * vy)
}

/// `SHAPE_POINTS` points spaced evenly along the polyline; `None` for a path of no length.
fn resample(xs: &[i32], ys: &[i32], count: usize) -> Option<Vec<f64>> {
    if count < 2 {
        return None;
    }
    let seg_len = |i: usize| ((xs[i] - xs[i - 1]) as f64).hypot((ys[i] - ys[i - 1]) as f64);
    let length: f64 = (1..count).map(seg_len).sum();
    if length <= 0.0 {
        return None;
    }
    let step = length / (SHAPE_POINTS - 1) as f64;
    let mut out = vec![0.0; 2 * SHAPE_POINTS];
    let mut seg = 1usize;
    let mut walked = 0.0;
    for k in 0..SHAPE_POINTS {
        let target = k as f64 * step;
        while seg < count - 1 && walked + seg_len(seg) < target {
            walked += seg_len(seg);
            seg += 1;
        }
        let sl = seg_len(seg);
        let t = if sl == 0.0 { 0.0 } else { ((target - walked) / sl).clamp(0.0, 1.0) };
        out[2 * k] = xs[seg - 1] as f64 + t * (xs[seg] - xs[seg - 1]) as f64;
        out[2 * k + 1] = ys[seg - 1] as f64 + t * (ys[seg] - ys[seg - 1]) as f64;
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn row() -> (Vec<Key>, HashMap<u16, usize>) {
        let mut keys = Vec::new();
        let mut map = HashMap::new();
        for (i, c) in "abcdefghij".chars().enumerate() {
            keys.push(Key { x: i as i32 * 100, y: 0, width: 100, height: 100, ..Default::default() });
            map.insert(c as u16, i);
        }
        (keys, map)
    }

    fn w(s: &str, f: i32) -> Word {
        Word { chars: s.encode_utf16().collect(), frequency: f }
    }

    #[test]
    fn straight_swipe_finds_the_word() {
        let (keys, map) = row();
        let mut d = Decoder::new(0.0, 3, 1, 150, keys, map, HashMap::new(), Tuning::default());
        d.set_words(vec![w("ab", 1), w("ae", 1), w("ai", 1)]);
        for x in (50..=450).step_by(10) {
            d.add_point(x, 50);
        }
        assert_eq!(d.candidates().first().map(String::as_str), Some("ae"));
    }

    #[test]
    fn a_far_start_key_is_not_a_candidate() {
        let (keys, map) = row();
        let mut d = Decoder::new(0.0, 3, 1, 150, keys, map, HashMap::new(), Tuning::default());
        d.set_words(vec![w("je", 1)]);
        for x in (50..=450).step_by(10) {
            d.add_point(x, 50);
        }
        assert!(d.candidates().is_empty());
    }

    /// Owner's report, 21 Dec 2026: a hand's wobble on a long straight stroke became corners, each paid the distance to
    /// a far end of the word's path, and «سلام» along the middle row lost to words that turn there.
    #[test]
    fn a_wobble_on_a_straight_stroke_costs_its_distance_from_the_stroke() {
        let word = [50, 50, 950, 50];
        let wobbly = [50, 50, 300, 57, 500, 44, 700, 56, 950, 50];
        let d = distance_aligned(&wobbly, &word, MINIMUM_DISTANCE_FILTER, 60.0);
        assert!(d < 25.0, "three wobbles of 6 or 7 px cost {d}");
        // The point where the finger lifts is not a wobble: stopping half way still costs the way left.
        let short = [50, 50, 500, 50];
        assert!(distance_aligned(&short, &word, MINIMUM_DISTANCE_FILTER, 60.0) >= 450.0);
    }

    #[test]
    fn cosine_edge_cases() {
        assert_eq!(cosine(0.0, 0.0, 1.0, 0.0), 1.0);
        assert!((cosine(1.0, 0.0, -1.0, 0.0) + 1.0).abs() < 1e-12);
    }
}
