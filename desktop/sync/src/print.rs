//! Recognises equal sounds and draws them: the same calculations as `SoundPrint.kt` and `Waveform.kt`.

use std::collections::HashMap;
use std::f64::consts::PI;

pub const RATE: usize = 11_025;
const WINDOW: usize = 4096;
const HOP: usize = 512;
const BANDS: usize = 33;
const MIN_FRAMES: usize = 86; // 4 seconds

/// One 32-bit number every 46 ms, from mono samples at [`RATE`]. Silent stretches give 0.
pub fn print(samples: &[f32]) -> Vec<u32> {
    if samples.len() < WINDOW {
        return vec![];
    }
    let hann: Vec<f32> = (0..WINDOW).map(|i| (0.5 - 0.5 * (2.0 * PI * i as f64 / WINDOW as f64).cos()) as f32).collect();
    let edges: Vec<usize> = (0..=BANDS).map(|i| ((300f64.ln() + (3000f64.ln() - 300f64.ln()) * i as f64 / BANDS as f64).exp() * WINDOW as f64 / RATE as f64) as usize).collect();
    let turns: Vec<(f32, f32)> = (0..WINDOW / 2).map(|i| { let a = 2.0 * PI * i as f64 / WINDOW as f64; (a.cos() as f32, -a.sin() as f32) }).collect();
    let mut last: Option<Vec<f64>> = None;
    (0..=(samples.len() - WINDOW) / HOP).map(|n| {
        let mut re: Vec<f32> = samples[n * HOP..n * HOP + WINDOW].iter().zip(&hann).map(|(s, h)| s * h).collect();
        let mut im = vec![0f32; WINDOW];
        fft(&mut re, &mut im, &turns);
        let energy: Vec<f64> = (0..BANDS).map(|b| (edges[b]..edges[b + 1].max(edges[b] + 1)).map(|k| (re[k] as f64).powi(2) + (im[k] as f64).powi(2)).sum()).collect();
        let before = last.replace(energy.clone());
        match before {
            Some(l) if energy.iter().sum::<f64>() >= 0.01 => (0..32).filter(|&b| energy[b] - energy[b + 1] - (l[b] - l[b + 1]) > 0.0).fold(0, |bits, b| bits | 1 << b),
            _ => 0,
        }
    }).collect()
}

fn fft(re: &mut [f32], im: &mut [f32], turns: &[(f32, f32)]) {
    let n = re.len();
    let mut j = 0;
    for i in 1..n {
        let mut bit = n >> 1;
        while j & bit != 0 {
            j ^= bit;
            bit >>= 1;
        }
        j ^= bit;
        if i < j {
            re.swap(i, j);
            im.swap(i, j);
        }
    }
    let mut size = 2;
    while size <= n {
        let (half, step) = (size / 2, n / size);
        for start in (0..n).step_by(size) {
            for k in 0..half {
                let (a, b, (c, s)) = (start + k, start + k + half, turns[k * step]);
                let (x, y) = (re[b] * c - im[b] * s, re[b] * s + im[b] * c);
                re[b] = re[a] - x;
                im[b] = im[a] - y;
                re[a] += x;
                im[a] += y;
            }
        }
        size *= 2;
    }
}

/// Whether most of the shorter sound is found, in order, inside the other.
pub fn same(a: &[u32], b: &[u32]) -> bool {
    let (short, long) = if a.len() <= b.len() { (a, b) } else { (b, a) };
    if short.len() < MIN_FRAMES {
        return false;
    }
    let mut places: HashMap<u32, Vec<i64>> = HashMap::new();
    long.iter().enumerate().filter(|(_, v)| **v != 0).for_each(|(i, v)| places.entry(*v).or_default().push(i as i64));
    let mut votes: HashMap<i64, u32> = HashMap::new();
    for (i, v) in short.iter().enumerate() {
        places.get(v).into_iter().flatten().take(20).for_each(|p| *votes.entry(p - i as i64).or_default() += 1);
    }
    let mut votes: Vec<_> = votes.into_iter().collect();
    votes.sort_by_key(|(shift, n)| (std::cmp::Reverse(*n), *shift));
    votes.iter().take(8).any(|(shift, _)| matches(short, long, *shift))
}

fn matches(short: &[u32], long: &[u32], shift: i64) -> bool {
    let (from, to) = (0.max(-shift), (short.len() as i64).min(long.len() as i64 - shift));
    if to - from < (MIN_FRAMES as i64).max((short.len() as f64 * 0.8) as i64) {
        return false;
    }
    let (mut wrong, mut used) = (0u64, 0usize);
    for i in from..to {
        let (a, b) = (short[i as usize], long[(i + shift) as usize]);
        if a != 0 || b != 0 {
            wrong += (a ^ b).count_ones() as u64;
            used += 1;
        }
    }
    used >= MIN_FRAMES && (wrong as f64) < used as f64 * 32.0 * 0.28
}

/// Heights of the 80 bars that picture a sound.
pub fn wave(samples: &[f32]) -> Vec<u8> {
    const BARS: usize = 80;
    if samples.is_empty() {
        return vec![0; BARS];
    }
    let loud: Vec<f64> = (0..BARS).map(|b| {
        let from = (b * samples.len() / BARS).min(samples.len() - 1);
        let part = &samples[from..((b + 1) * samples.len() / BARS).clamp(from + 1, samples.len())];
        (part.iter().map(|v| (*v as f64).powi(2)).sum::<f64>() / part.len() as f64).sqrt()
    }).collect();
    let top = loud.iter().cloned().fold(0.0, f64::max);
    if top < 1e-4 {
        return vec![0; BARS];
    }
    loud.iter().map(|v| (255.0 * (v / top).powf(0.75)) as u8).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Notes chosen by `seed`, `seconds` long.
    fn tune(seed: u32, seconds: usize) -> Vec<f32> {
        let mut state = seed;
        let mut note = 0.0;
        (0..seconds * RATE).map(|i| {
            if i % (RATE / 4) == 0 {
                state = state.wrapping_mul(1_103_515_245).wrapping_add(12_345);
                note = 330.0 * 2f64.powf((state >> 16) as f64 % 30.0 / 12.0);
            }
            let t = i as f64 / RATE as f64;
            (0.3 * (2.0 * PI * note * t).sin() + 0.1 * (4.0 * PI * note * t).sin()) as f32
        }).collect()
    }

    #[test]
    fn finds_repeats() {
        let song = tune(7, 20);
        let first = print(&song);
        let quieter: Vec<f32> = song[RATE * 2 + 100..].iter().enumerate().map(|(i, v)| v * 0.4 + ((i * 7919) % 101) as f32 / 101.0 * 0.004).collect();
        assert!(same(&first, &print(&quieter)));
        assert!(!same(&first, &print(&tune(8, 20))));
        assert!(!same(&first, &print(&song[..RATE * 2])));
        assert!(!same(&print(&vec![0.0; RATE * 10]), &print(&vec![0.0; RATE * 10])));
    }

    #[test]
    fn draws() {
        let w = wave(&(0..80_000).map(|i| if i < 40_000 { 0.5 } else { 0.1 }).collect::<Vec<_>>());
        assert_eq!((w.len(), w[0]), (80, 255));
        assert!(w[79] > 50 && w[79] < 100);
        assert_eq!(wave(&[]), [0; 80]);
        assert_eq!(wave(&[0.3]).len(), 80);
    }
}
