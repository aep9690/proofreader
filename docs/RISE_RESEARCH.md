# Published rise rates and dough density

What the first guess in `rust/core/src/rise.rs`, the `Q10` in `warmth.rs` and the density in `weight.rs`
rest on. Past bakes of
the same recipe should replace the first guess.

## Result

The final rise, delay and Q10 fit the evidence and were kept. The rate was raised from 0.8 to 1.0.

| Value, at 25 °C | Typical | 80 % range | 95 % range | Studies |
|---|---|---|---|---|
| Final rise (1 = doubled) | 2.5 | 1.3–4.7 | 0.9–6.7 | 0.8–4.2 |
| Fastest rate, per hour | 1.0 | 0.4–2.8 | 0.2–4.8 | 0.4–4.4 |
| Delay, hours | 0.4 | −0.2–1.0 | −0.6–1.4 | 0.3–1.5 |
| Q10 | 2.0 | fixed | fixed | 2.0–2.4 |

The typical curve doubles in 1.5 h and triples in 3.0 h.

- **Final rise:** uncertain in both directions. Martin's fits had to extrapolate, "in some cases
  overestimating and underestimating the true values", and are heights in a pan, not volumes. The
  lowest (0.82) is just outside the 95 % range.
- **Rate:** a judgement between the studies. Their middle is about 1.3, counting Martin,
  Gally/Romano and Dalvi equally. 1.0 is a little lower because home doughs often hold less yeast
  (an assumption). Yeast alone doesn't explain the differences, though: Martin's 2 % instant yeast
  gave the slowest rates.
- **Baking advice** supports it: the first rise "typically takes around 1 to 2 hours", usually
  doubling the dough; 22–26 °C suits most breads ([King Arthur Baking][ka]).
- **Delay:** can be negative, since the dough may already be rising at the first scan. The longest
  (1.5 h) is just outside the 95 % range, and only if that dough was at 35 °C.

## Studies of dough

Converted to 25 °C by dividing rates, and multiplying delays, by 2^((T − 25)/10).

| Study | Dough | As published | At 25 °C |
|---|---|---|---|
| [Martin][martin], dissertation, Table 11 | 15 wheat flours, 2 % instant yeast, 2 % sugar, 2 % salt, 32 °C. *Height* in a loaf pan. | final 0.82–1.62; rate 0.0102–0.0186 /min; delay 10.5–23.4 min | rate 0.38–0.69 /h; delay 0.28–0.63 h |
| Gally 2017 and Romano 2007, as quoted by Martin | Conditions not given there | final 2.97–4.2; rate 0.039–0.046 /min; delay 16.2–44.3 min | if at 32 °C: rate 1.4–1.7 /h, delay 0.44–1.2 h; if at 35 °C: 1.2–1.4 /h, 0.54–1.5 h |
| [Dalvi 2016][dalvi], dry yeast | Wheat dough, 1.5 % dry yeast, 6.5 % sugar, 6 % margarine, 28 °C, 20 cm³ in a cylinder | logistic curve: end 88.5 cm³, 0.0328 /min | final 3.4; rate 1.8 /h |
| Same, fresh yeast | 4.5 % fresh yeast | logistic curve: end 85.6 cm³, 0.0836 /min | final 3.3; rate 4.4 /h |
| [Gally 2017][gally], abstract | Proofing towards 35 °C, usually warming 0.065 °C/min | 3 times the volume in 122 min; in 65–70 min when heated at 1–10 °C/min | see below |

- Martin: the dough started cooler than 32 °C, so its true rate at 25 °C is somewhat higher.
- Dalvi: the fastest rate of a logistic curve is its rate × end volume / 4, here divided by the
  starting volume. The yeast had been activated at 35 °C, so the dough was probably warmer than
  28 °C and the rate at 25 °C lower than shown.
- Gally as a check, against 3.0 h for the typical curve to triple:
  - Slow warming: 122 min equal 3.1 h at 25 °C, assuming the dough reached 35 °C just at the end.
  - Fast heating: 65–70 min equal 2.2–2.3 h at 25 °C, taking the dough to be at 35 °C throughout.
    That is faster than the typical curve, but well within its range.

## Temperature

| Study | What | Q10, 25 to 35 °C |
|---|---|---|
| [Itoh & Takahashi 1984][itoh], abstract | Bakery yeast growing in liquid: 56.3 ± 5.1 kJ/mol | 2.1 (1.95–2.23), from the Arrhenius equation |
| [Student experiment][ubc] | Baker's yeast in sugar water, gas production | 2.37 |

Neither is dough. Gas production from glucose was fastest at 35 °C among 20, 25, 30, 35 and 40 °C
([Slaa 2009][slaa], abstract; not dough either). The model only stops speeding up at 38 °C and never
slows, so it may be too fast for very warm dough.

## Ingredients (not in the model yet, issue #37)

- **Sugar:** in white flour adjusted for diastatic activity, gas stayed constant up to 6 % sucrose.
  The same abstract says dough with 6 % sucrose made 10–30 % less gas than dough without, depending
  on the water ([Gélinas & McKinnon 2018][gelinas]). 1–4 % sugar made yeast more active, more than
  that less ([Vucurovic 2017][vucurovic], abstract). So the effect of up to 6 % is unclear.
- **Salt:** 1.5 % salt cut gas production by "only about 9 %". The article calls that minor, and
  blames slower rising mostly on stiffer gluten ([Cargill][cargill]).

## Density of fresh dough

**1.06 kg/L for dough just mixed, before its first rise; 8 in 10 doughs from 0.96 to 1.17.** This is a judgement
from the numbers below, not a measurement of the owner's dough. It is a gas-free density of 1.25 with
15 % gas (6 to 23 %).

| Study | Dough | Density, kg/L | Gas |
|---|---|---|---|
| [Campbell 1993][campbell], own dough | Lean, 61 % water, mixed at normal pressure | 1.18 frozen and thawed; about 1.145 unfrozen, which it says is "about 3% smaller"; gas-free 1.266–1.276, frozen and thawed | 7 % |
| Same, from Chamberlain 1970 | Three flours, about 53–60 % water, three mixing speeds | 1.16–1.19; gas-free 1.25–1.28 | 6–9 % |
| [Elmehdi 2004][elmehdi] | Lean, 63 % water, no yeast | 1.18 from its fitted line; gas-free 1.285 | 8 % |
| Baker & Mize 1941, as quoted there | No yeast | 1.15; mixed under vacuum 1.25 | 8 % |
| Junge 1981, as quoted by [a Kansas State thesis][ksu] | From early mixing to overmixed | 1.20 to 1.10 | |
| [Raad 2025][raad], thesis | Lean, 57 % water, 2 % yeast, mixed in air | 1.06–1.07 from its gas share | 13–14 % |
| Same, after 20 min rest and rolling out | | 0.93–0.95 from its gas share | 23–25 % |
| [Kansas State thesis][ksu] | Yeasted, fermented, punched twice and moulded; X-ray | about 0.86, taking 1.25 gas-free | 31 % |

- **Gas matters most.** Mixing alone leaves 6–15 %. Yeast then adds more: about 24 %
  after a rest and rolling out, 31 % after a whole first rise and shaping. So this value suits a first rise scanned soon
  after mixing. Before a second rise the dough is less dense than this says.
- **Water matters little.** From the ingredients' densities (flour 1.45, water 1.00, salt 2.17, as in
  Campbell), gas-free dough is 1.24 with 60 % water and 1.21 with 80 %. Measured values are 1–4 %
  higher. Part of that may be flour taking up water; in Campbell's own dough the freezing
  explains all of it.
- **Butter, sugar, egg and milk** nearly cancel out: butter is lighter than dough and sugar heavier. The
  same sum gives 1.25 for a cinnamon roll dough (per 100 flour: 45 milk, 12 egg, 12 butter, 12 sugar) and
  1.23 with 25 butter and 20 sugar. For these four ingredients I used usual densities, not a source.
- **Air in enriched dough is not known.** No measured density of one was found. More sugar meant less gas after
  mixing ([Trinh 2015][trinh]), and shortening a lower density ([Mehta 2009][mehta]). A
  [volume calculator][handy] says 1.06–1.11, without a source.

To replace this: weigh a piece of the dough right after mixing, push it under water in a measuring jug, and
divide its weight by the rise of the water.

## How often the ranges are right

Each likely range should hold the truth for 80 % of doughs. Checked on 2,000 simulated doughs per
number, scanned every half hour at 25 °C with 8 % error per scan. "Any" doughs vary as the first
guess says. "Slow" ones have a rate one spread below typical and a delay one spread above it (0.45 per
hour, 0.9 h), "very slow" ones two (0.2 per hour, 1.4 h); "fast" ones the opposite of slow (2.2 per
hour, −0.1 h). This shows whether the estimate is consistent, not whether real doughs follow the curve.

Percent of doughs whose rise half an hour after the last scan was in the range, by number of scans:

| Doughs | 1 | 2 | 3 | 4 | 5 | 6 | 12 |
|---|---|---|---|---|---|---|---|
| Any | 81 | 80 | 81 | 81 | 79 | 80 | 80 |
| Slow | 99 | 89 | 90 | 89 | 84 | 83 | 77 |
| Very slow | 98 | 38 | 28 | 54 | 73 | 78 | 79 |
| Fast | 3 | 89 | 81 | 81 | 78 | 79 | 77 |

Percent of doughs that did double, whose time of doubling was in the range:

| Doughs | 1 | 2 | 3 | 4 | 5 | 6 | 12 |
|---|---|---|---|---|---|---|---|
| Any | 86 | 85 | 86 | 86 | 83 | 82 | 81 |
| Slow | 100 | 100 | 99 | 98 | 90 | 86 | 81 |
| Very slow | 43 | 20 | 78 | 89 | 93 | 91 | 82 |
| Fast | 8 | 83 | 78 | 78 | 77 | 77 | 76 |

Percent of forecasts by `proofreader-rise --check` that held the time of the next scan:

| Doughs | 1 | 2 | 3 | 4 | 5 | 6 | 12 |
|---|---|---|---|---|---|---|---|
| Any | 82 | 81 | 79 | 76 | 73 | 75 | 72 |
| Slow | 96 | 80 | 85 | 86 | 80 | 77 | 68 |
| Very slow | 96 | 66 | 57 | 65 | 75 | 76 | 67 |
| Fast | 12 | 89 | 76 | 75 | 75 | 76 | 76 |

- For any dough the first table is 80 % by design, and a test keeps it so. A single kind of dough can
  do better or worse. With one or two scans the estimate is mostly the first guess, so unusual doughs
  fall outside: with up to 3 scans, very slow ones are often forecast too early. Past bakes should
  fix that (issue #37).
- The second table is above 80 % because doughs that never double are left out.
- The check does worse as scans are added. Its range is for the true volume and gets narrower, but the
  hidden scan is as noisy as ever. The range wasn't widened: when the dough is truly ready is
  what matters, and `--check` should test the same range as the forecast.

To print the numbers again, in `rust/`:
`cargo test --release -p proofreader-core coverage_table -- --ignored --nocapture`

## How much was read

- In full: Dalvi (in Portuguese) and the student experiment.
- The passages quoted: King Arthur Baking.
- Only the parts on the model: Martin.
- Dough density, in full: Campbell 1993 (all 5 pages). Only the parts on density or gas: Elmehdi, Raad, the Kansas
  State thesis. Abstract only: Trinh. Search excerpt only: Mehta.
- Abstract only: Gally, Itoh, Slaa, Vucurovic. Search excerpt only: Gélinas (its abstract), Cargill.
  Romano 2007 was not read at all.

[martin]: https://escholarship.org/uc/item/9g79p4q4
[dalvi]: https://repositorio.ufmg.br/bitstream/1843/57077/2/MODELAGEM%20MATEM%c3%81TICA%20DO%20CRESCIMENTO%20DA%20MASSA%20DE%20P%c3%83O%20COM%20%20DIFERENTES%20TIPOS%20DE%20FERMENTOS%20BIOL%c3%93GICOS%20.pdf
[gally]: https://scispace.com/papers/proofing-of-bread-dough-assisted-by-ohmic-heating-5dnq26u34l
[ka]: https://www.kingarthurbaking.com/blog/2023/08/31/proofing-bread
[slaa]: https://scispace.com/papers/yeast-and-fermentation-the-optimal-temperature-46za6zjmni
[itoh]: https://scispace.com/papers/calorimetric-studies-of-microbial-growth-kinetic-analysis-of-59s5ye9zdo
[ubc]: https://ojs.library.ubc.ca/index.php/expedition/article/download/201338/193680
[gelinas]: https://profils-profiles.science.gc.ca/en/publication/baking-tests-effect-sucrose-and-water-yeast-gassing-power
[vucurovic]: https://scispace.com/papers/the-influence-of-table-salt-white-sugar-and-complex-bakery-33cf9eyvtn
[cargill]: https://www.cargill.com/salt-in-perspective/salt-in-bread-dough
[campbell]: https://www.cerealsgrains.org/publications/cc/backissues/1993/Documents/70_517.pdf
[elmehdi]: https://www.physics.umanitoba.ca/~jhpage/PDF_Files/Elmehdi%20-%202004%20-%20CerealChem%20-%20Effect%20of%20Mixing%20Under%20Reduced%20Pressure%20on%20Mechanical%20Properties%20of%20Bread%20Dough.pdf
[ksu]: https://krex.k-state.edu/server/api/core/bitstreams/c52caa33-075e-40f4-ae7b-ecf7dc4b7cb2/content
[raad]: https://theses.fr/2025ONIR0011/document
[trinh]: https://eprints.hud.ac.uk/id/eprint/22787/
[mehta]: https://scispace.com/papers/ultrasonic-investigation-of-the-effect-of-vegetable-4s1r7m91cr
[handy]: https://handychefdom.com/dough-volume-calculator/
