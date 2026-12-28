//! On a phone or emulator (adb shell): opens the AAudio microphone like the app and reads one second.
fn main() {
    let Some(mut mic) = mirza_voice_core::Mic::open(16_000) else {
        println!("open failed (the app would use AudioRecord)");
        return;
    };
    println!("open ok, session {}", mic.session_id());
    let start = std::time::Instant::now();
    let (mut total, mut reads, mut energy) = (0usize, 0, 0f64);
    while total < 16_000 {
        match mic.read(640, 200) {
            Ok(s) => {
                total += s.len();
                reads += 1;
                energy += s.iter().map(|&v| (v as f64) * (v as f64)).sum::<f64>();
            }
            Err(e) => {
                println!("read error {e}");
                return;
            }
        }
    }
    println!("{total} samples in {reads} reads, {:.0} ms, rms {:.1}", start.elapsed().as_secs_f64() * 1000.0, (energy / total as f64).sqrt());
}
