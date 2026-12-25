# Published rise rates

What the first guess in `rust/core/src/rise.rs` and the `Q10` in `warmth.rs` rest on. Past bakes of
the same recipe should replace the first guess.

## Result

The current values fit the evidence, so they were kept.

| Value, at 25 °C | Typical | Mostly (8 in 10) | Nearly always (95 %) | Studies |
|---|---|---|---|---|
| Final rise (1 = doubled) | 2.5 | 1.3–4.7 | 0.9–6.8 | 0.8–4.2 |
| Fastest rate, per hour | 0.8 | 0.3–2.2 | 0.2–4.0 | 0.4–4.4 |
| Delay, hours | 0.4 | −0.2–1.0 | −0.6–1.4 | 0.3–1.5 |
| Q10 | 2.0 | fixed | fixed | 2.0–2.4 |

- **Final rise:** the lowest values (0.82, just outside the 95 % range) are from Martin. Many of
  those curves had not levelled off, so the true ones are probably higher.
- **Rate:** 0.8 is below the middle of the studies. Lab doughs hold 1.5–2 % dry yeast or 4.5 %
  fresh yeast; home recipes often use less (a judgement, not from a study). Only the dough with
  4.5 % fresh yeast is above the 95 % range.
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
| [Gally 2017][gally], abstract | Proofing towards 35 °C, warming 0.065 °C/min | 3 times the volume in 122 min | see below |

- Martin: the dough started cooler than 32 °C, so its true rate at 25 °C is somewhat higher.
- Dalvi: the fastest rate of a logistic curve is its rate × end volume / 4, here divided by the
  starting volume. The yeast had been activated at 35 °C, so the dough was probably warmer than
  28 °C and the rate at 25 °C lower than shown.
- Gally as a check: assuming the dough reached 35 °C just at the end, 122 min equal 3.1 h at 25 °C.
  The typical curve takes 3.8 h to triple.

## Temperature

| Study | What | Q10, 25 to 35 °C |
|---|---|---|
| [Itoh & Takahashi 1984][itoh], abstract | Bakery yeast growing in liquid: 56.3 ± 5.1 kJ/mol | 2.1 (1.95–2.23), from the Arrhenius equation |
| [Student experiment][ubc] | Baker's yeast in sugar water, gas production | 2.37 |

Neither is dough. Abstracts say yeast slows above about 35 to 37 °C; the model only stops
speeding up at 38 °C, so it may be too fast for very warm dough.

## Ingredients (not in the model yet, issue #37)

- **Sugar:** dough with 6 % sucrose made 10–30 % less gas than dough without, depending on the water
  ([Gélinas & McKinnon 2018][gelinas], abstract). 1–4 % sugar made yeast more active, more than that
  less ([Vucurovic 2017][vucurovic], abstract).
- **Salt:** 1.5 % salt cut gas production by about 9 % ([Cargill][cargill], quoting a study it
  doesn't name in the excerpt read; search excerpt only).

## How much was read

- In full: Dalvi (in Portuguese) and the student experiment.
- Only the parts on the model: Martin.
- Abstract or search excerpt only: the rest. Romano 2007 was not read at all.

[martin]: https://escholarship.org/uc/item/9g79p4q4
[dalvi]: https://repositorio.ufmg.br/bitstream/1843/57077/2/MODELAGEM%20MATEM%c3%81TICA%20DO%20CRESCIMENTO%20DA%20MASSA%20DE%20P%c3%83O%20COM%20%20DIFERENTES%20TIPOS%20DE%20FERMENTOS%20BIOL%c3%93GICOS%20.pdf
[gally]: https://scispace.com/papers/proofing-of-bread-dough-assisted-by-ohmic-heating-5dnq26u34l
[itoh]: https://scispace.com/papers/calorimetric-studies-of-microbial-growth-kinetic-analysis-of-59s5ye9zdo
[ubc]: https://ojs.library.ubc.ca/index.php/expedition/article/download/201338/193680
[gelinas]: https://profils-profiles.science.gc.ca/en/publication/baking-tests-effect-sucrose-and-water-yeast-gassing-power
[vucurovic]: https://scispace.com/papers/the-influence-of-table-salt-white-sugar-and-complex-bakery-33cf9eyvtn
[cargill]: https://www.cargill.com/salt-in-perspective/salt-in-bread-dough
