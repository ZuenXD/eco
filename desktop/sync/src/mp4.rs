//! Takes the audio out of an MP4 video without touching it: the same bytes, in a file of their own.

type Span = std::ops::Range<usize>;

/// Boxes inside `within`: kind, whole box and contents. Nothing when any of them is damaged.
fn boxes(data: &[u8], within: Span) -> Option<Vec<([u8; 4], Span, Span)>> {
    let (mut at, mut out) = (within.start, vec![]);
    while at < within.end {
        let mut size = be32(data, at)? as usize;
        let kind: [u8; 4] = data.get(at + 4..at + 8)?.try_into().ok()?;
        let mut head = 8;
        if size == 1 {
            size = usize::try_from(be64(data, at + 8)?).ok()?;
            head = 16;
        } else if size == 0 {
            size = within.end - at;
        }
        let end = at.checked_add(size).filter(|e| size >= head && *e <= within.end)?;
        out.push((kind, at..end, at + head..end));
        at = end;
    }
    Some(out)
}

fn be32(data: &[u8], at: usize) -> Option<u32> {
    Some(u32::from_be_bytes(data.get(at..at.checked_add(4)?)?.try_into().ok()?))
}
fn be64(data: &[u8], at: usize) -> Option<u64> {
    Some(u64::from_be_bytes(data.get(at..at.checked_add(8)?)?.try_into().ok()?))
}

fn child(data: &[u8], within: &Span, kind: &[u8; 4]) -> Option<(Span, Span)> {
    boxes(data, within.clone())?.into_iter().find(|b| b.0 == *kind).map(|b| (b.1, b.2))
}

/// The sound of `data` as M4A, or nothing when it is not an ordinary MP4 with one: then the file is kept as it came.
pub fn audio_only(data: &[u8]) -> Option<Vec<u8>> {
    if data.get(4..8)? != b"ftyp" {
        return None;
    }
    let (_, moov) = child(data, &(0..data.len()), b"moov")?;
    let parts = boxes(data, moov)?;
    // Fragmented files keep their samples elsewhere.
    if parts.iter().any(|p| p.0 == *b"mvex") {
        return None;
    }
    let header = parts.iter().find(|p| p.0 == *b"mvhd")?.1.clone();
    let (trak, inner) = parts.iter().filter(|p| p.0 == *b"trak").find_map(|p| {
        let mdia = child(data, &p.2, b"mdia")?.1;
        let hdlr = child(data, &mdia, b"hdlr")?.1;
        (data.get(hdlr.start + 8..hdlr.start + 12)? == b"soun").then(|| (p.1.clone(), p.2.clone()))
    })?;
    let mdia = child(data, &inner, b"mdia")?;
    let minf = child(data, &mdia.1, b"minf")?;
    let stbl = child(data, &minf.1, b"stbl")?;
    let tables = boxes(data, stbl.1.clone())?;
    let table = |kind: &[u8; 4]| tables.iter().find(|b| b.0 == *kind).map(|b| b.2.clone());

    let (offsets, wide) = match table(b"stco") {
        Some(t) => (t, false),
        None => (table(b"co64")?, true),
    };
    let chunks = be32(data, offsets.start + 4)? as usize;
    let (sizes, runs) = (table(b"stsz")?, table(b"stsc")?);
    let (fixed, samples) = (be32(data, sizes.start + 4)? as usize, be32(data, sizes.start + 8)? as usize);
    let entries = be32(data, runs.start + 4)? as usize;
    if chunks == 0 || samples == 0 || entries == 0 || chunks > data.len() / 4 || entries > data.len() / 12 {
        return None;
    }

    // Where each run of samples is, and how long.
    let (mut sample, mut entry) = (0, 0);
    let mut pieces: Vec<Span> = Vec::with_capacity(chunks);
    for chunk in 0..chunks {
        while entry + 1 < entries && be32(data, runs.start + 8 + 12 * (entry + 1))? as usize <= chunk + 1 {
            entry += 1;
        }
        let inside = (be32(data, runs.start + 12 + 12 * entry)? as usize).min(samples - sample);
        let mut length = 0usize;
        if fixed > 0 {
            length = fixed.checked_mul(inside)?;
        } else {
            for i in sample..sample + inside {
                length = length.checked_add(be32(data, sizes.start + 12 + 4 * i)? as usize)?;
            }
        }
        sample += inside;
        let from = if wide { usize::try_from(be64(data, offsets.start + 8 + 8 * chunk)?).ok()? } else { be32(data, offsets.start + 8 + 4 * chunk)? as usize };
        let to = from.checked_add(length).filter(|e| *e <= data.len())?;
        pieces.push(from..to);
    }
    let total: usize = pieces.iter().map(|p| p.len()).sum();
    if sample != samples || total > data.len() {
        return None;
    }

    // The same boxes around a new table of offsets.
    let size = |n: usize| u32::try_from(n).ok().map(u32::to_be_bytes);
    let rebuild = |offsets: &[u32]| -> Option<Vec<u8>> {
        let mut inside = vec![];
        for (kind, whole, _) in &tables {
            if kind == b"stco" || kind == b"co64" {
                inside.extend(size(16 + 4 * offsets.len())?);
                inside.extend(b"stco\0\0\0\0");
                inside.extend(size(offsets.len())?);
                offsets.iter().for_each(|o| inside.extend(o.to_be_bytes()));
            } else if kind != b"sgpd" && kind != b"sbgp" {
                inside.extend(&data[whole.clone()]);
            }
        }
        let mut outer = stbl.0.clone();
        let mut made = wrap(b"stbl", &inside)?;
        for (kind, (whole, contents)) in [(b"minf", &minf), (b"mdia", &mdia), (b"trak", &(trak.clone(), inner.clone()))] {
            let mut around = data[contents.start..outer.start].to_vec();
            around.extend(made);
            around.extend(&data[outer.end..contents.end]);
            made = wrap(kind, &around)?;
            outer = whole.clone();
        }
        let mut moov = data[header.clone()].to_vec();
        moov.extend(made);
        wrap(b"moov", &moov)
    };
    let mut out = wrap(b"ftyp", b"M4A \0\0\0\0M4A mp42isom")?;
    let start = out.len() + rebuild(&vec![0; chunks])?.len() + 8;
    let mut at = start;
    let mut moved = Vec::with_capacity(chunks);
    for p in &pieces {
        moved.push(u32::try_from(at).ok()?);
        at += p.len();
    }
    out.extend(rebuild(&moved)?);
    out.extend(size(total + 8)?);
    out.extend(b"mdat");
    pieces.into_iter().for_each(|p| out.extend(&data[p]));
    Some(out)
}

fn wrap(kind: &[u8; 4], contents: &[u8]) -> Option<Vec<u8>> {
    let mut out = u32::try_from(contents.len() + 8).ok()?.to_be_bytes().to_vec();
    out.extend(kind);
    out.extend(contents);
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::process::Command;

    /// Needs ffmpeg: the sound has to come out bit by bit as it was.
    #[test]
    fn takes_the_exact_audio_out() {
        let dir = std::env::temp_dir().join(format!("eco-mp4-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let (video, sound) = (dir.join("v.mp4"), dir.join("a.m4a"));
        let make = Command::new("ffmpeg").args(["-y", "-v", "error", "-f", "lavfi", "-i", "testsrc=d=6:s=320x240", "-f", "lavfi", "-i", "sine=f=440:d=6", "-c:v", "mpeg4", "-c:a", "aac", "-shortest"]).arg(&video).status();
        if !make.is_ok_and(|s| s.success()) {
            return;
        }
        let whole = std::fs::read(&video).unwrap();
        let alone = audio_only(&whole).unwrap();
        assert!(alone.len() < whole.len() / 2);
        std::fs::write(&sound, &alone).unwrap();
        let heard = |f| Command::new("ffmpeg").args(["-v", "error", "-xerror", "-i"]).arg(f).args(["-map", "0:a", "-f", "md5", "-"]).output().unwrap().stdout;
        let first = heard(&video);
        assert!(first.starts_with(b"MD5=") && first == heard(&sound));
        assert!(audio_only(&alone).is_some());

        // Damaged files are refused, never a crash.
        for cut in (0..whole.len()).step_by(997) {
            let _ = audio_only(&whole[..cut]);
        }
        let moov = whole.windows(4).position(|w| w == b"moov").unwrap();
        for i in moov..whole.len() {
            let mut bad = whole.clone();
            bad[i] ^= 0xff;
            let _ = audio_only(&bad);
        }
        assert_eq!(audio_only(b"no soy un video"), None);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
