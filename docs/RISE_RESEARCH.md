# Published rise rates

What the first guess in `rust/core/src/rise.rs` and the `Q10` in `warmth.rs` rest on. Past bakes of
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
