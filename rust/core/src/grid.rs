//! Neighbourhood operations on small 2D grids: image masks and height maps.

/// Size of a grid stored row by row, and the neighbourhood operations on it.
#[derive(Clone, Copy)]
pub(crate) struct Grid {
    pub(crate) w: usize,
    pub(crate) h: usize,
}

impl Grid {
    /// Steps from pixel `i` to the nearest image edge.
    pub(crate) fn border_distance(self, i: usize) -> usize {
        let (x, y) = (i % self.w, i / self.w);
        x.min(y).min(self.w - 1 - x).min(self.h - 1 - y)
    }

    /// Pixels at most `r` away in x and y, itself included.
    pub(crate) fn window(self, i: usize, r: usize) -> impl Iterator<Item = usize> {
        let (x, y) = (i % self.w, i / self.w);
        let columns = x.saturating_sub(r)..=(x + r).min(self.w - 1);
        (y.saturating_sub(r)..=(y + r).min(self.h - 1))
            .flat_map(move |row| columns.clone().map(move |c| row * self.w + c))
    }

    /// The pixels left, right, above and below.
    pub(crate) fn neighbours(self, i: usize) -> impl Iterator<Item = usize> {
        let (x, y) = (i % self.w, i / self.w);
        [
            (x > 0).then(|| i - 1),
            (x + 1 < self.w).then_some(i + 1),
            (y > 0).then(|| i - self.w),
            (y + 1 < self.h).then_some(i + self.w),
        ]
        .into_iter()
        .flatten()
    }

    pub(crate) fn grow(self, mask: &[bool], steps: usize) -> Vec<bool> {
        let set = |m: &[bool], i: usize| m.get(i).copied().unwrap_or(false);
        (0..steps).fold(mask.to_vec(), |m, _| {
            (0..m.len())
                .map(|i| set(&m, i) || self.neighbours(i).any(|j| set(&m, j)))
                .collect()
        })
    }

    /// Shrinks the region. The image edge doesn't count as outside, so dough that runs off
    /// the photo keeps its full width there.
    pub(crate) fn erode(self, mask: &[bool], steps: usize) -> Vec<bool> {
        let outside: Vec<bool> = mask.iter().map(|&m| !m).collect();
        self.grow(&outside, steps).iter().map(|&m| !m).collect()
    }

    /// The part of `mask` connected to `starts`.
    pub(crate) fn connected(
        self,
        mask: &[bool],
        starts: impl IntoIterator<Item = usize>,
    ) -> Vec<bool> {
        let mut found = vec![false; mask.len()];
        let mut todo: Vec<usize> = starts.into_iter().collect();
        while let Some(i) = todo.pop() {
            if mask.get(i) == Some(&true)
                && let Some(f) = found.get_mut(i)
                && !*f
            {
                *f = true;
                todo.extend(self.neighbours(i));
            }
        }
        found
    }

    pub(crate) fn fill_holes(self, mask: &[bool]) -> Vec<bool> {
        let outside: Vec<bool> = mask.iter().map(|&m| !m).collect();
        let edge = (0..mask.len()).filter(|&i| self.border_distance(i) == 0);
        self.connected(&outside, edge).iter().map(|&m| !m).collect()
    }

    /// Gaussian blur, standard deviation 1 pixel.
    pub(crate) fn smooth(self, values: &[f32]) -> Vec<f32> {
        const KERNEL: [(usize, f32); 5] = [(0, 1.0), (1, 4.0), (2, 6.0), (3, 4.0), (4, 1.0)];
        let pass = |v: &[f32], across: bool| -> Vec<f32> {
            (0..v.len())
                .map(|i| {
                    let (x, y) = (i % self.w, i / self.w);
                    let sum: f32 = KERNEL
                        .iter()
                        .filter_map(|&(k, weight)| {
                            // Repeat the edge pixel outside the image.
                            let j = if across {
                                y * self.w + (x + k).saturating_sub(2).min(self.w - 1)
                            } else {
                                (y + k).saturating_sub(2).min(self.h - 1) * self.w + x
                            };
                            v.get(j).map(|e| e * weight)
                        })
                        .sum();
                    sum / 16.0
                })
                .collect()
        };
        pass(&pass(values, true), false)
    }
}
