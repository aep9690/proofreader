//! Benchmarks (criterion). Run: `cargo bench -p proofreader-core`.
//! HTML reports land in `rust/target/criterion/`.
#![allow(missing_docs)]

use criterion::{Criterion, criterion_group, criterion_main};
use proofreader_core::volume_between;
use std::hint::black_box;

fn bench_volume(c: &mut Criterion) {
    // 256 × 192 is the resolution of ARCore's depth image.
    let n = 256 * 192;
    let reference = vec![0.0_f32; n];
    #[allow(clippy::cast_precision_loss)]
    let surface: Vec<f32> = (0..n).map(|i| 0.03 + (i % 7) as f32 * 1e-3).collect();
    c.bench_function("volume_between 256x192", |b| {
        b.iter(|| volume_between(black_box(&surface), black_box(&reference), black_box(1e-6)));
    });
}

criterion_group!(benches, bench_volume);
criterion_main!(benches);
