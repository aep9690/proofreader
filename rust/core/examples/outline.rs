//! Runs `dough_mask` on photos, to compare the phone with the desktop
//! (`uv run proofreader-outline-check` in `analysis/` builds and runs it on both).
//!
//! Usage: `outline FOLDER`. The folder holds `photos.rgb` (raw 1280 x 720 RGB photos, one after
//! the other) and `points.txt` (one line `u v` per photo: a point on the dough, as fractions of
//! the width and height). Writes `masks.txt`: one line per photo, `none` or 160 x 90 digits,
//! 1 on the dough. Prints the median and slowest time.
#![allow(clippy::print_stdout)]

use std::error::Error;
use std::fmt::Write as _;
use std::fs::{self, File};
use std::hint::black_box;
use std::io::Read as _;
use std::path::PathBuf;
use std::time::Instant;

use proofreader_core::dough_mask;

const WIDTH: usize = 1280;
const HEIGHT: usize = 720;
const RUNS: usize = 20;

fn main() -> Result<(), Box<dyn Error>> {
    let folder = PathBuf::from(std::env::args_os().nth(1).ok_or("usage: outline FOLDER")?);
    let points = fs::read_to_string(folder.join("points.txt"))?;
    let mut photos = File::open(folder.join("photos.rgb"))?;
    let mut rgb = vec![0; WIDTH * HEIGHT * 3];
    let mut times = Vec::new();
    let mut masks = String::new();
    for line in points.lines() {
        let (u, v) = line.split_once(' ').ok_or("a point needs two numbers")?;
        let point = (u.parse()?, v.parse()?);
        photos.read_exact(&mut rgb)?;
        let mut mask = None;
        for _ in 0..RUNS {
            let start = Instant::now();
            mask = black_box(dough_mask(black_box(&rgb), WIDTH, point)?);
            times.push(start.elapsed());
        }
        match mask {
            Some(mask) => masks.extend(mask.inside.iter().map(|&d| if d { '1' } else { '0' })),
            None => masks.write_str("none")?,
        }
        masks.push('\n');
    }
    fs::write(folder.join("masks.txt"), masks)?;
    times.sort_unstable();
    let median = times.get(times.len() / 2).ok_or("no photos")?;
    let slowest = times.last().ok_or("no photos")?;
    println!("median {median:.1?}, slowest {slowest:.1?} per photo");
    Ok(())
}
