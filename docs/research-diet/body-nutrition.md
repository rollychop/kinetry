# Body and nutrition research for Kinetry's diet module

Status: research for implementers, Dec 22, 2026. It covers fitness and nutrition estimates for healthy adults only. It is **not medical advice** and the app makes no medical claims.
Every number the app shows from this file is an **estimate** and must be labelled as one.

Contents: 1. Energy and targets · 2. Body fat without equipment · 3. Body categories ("skinny fat", body type) · 4. Safety and wellbeing rules · 5. Indian context · 6. Test vectors · 7. Sources

---

## 1. Energy, macros and targets

### 1.1 BMR (basal metabolic rate)

**Default: Mifflin–St Jeor** (kg, cm, years):

```
male:   BMR = 10*W + 6.25*H - 5*A + 5
female: BMR = 10*W + 6.25*H - 5*A - 161
```

- The ADA systematic review (Frankenfield 2005) found Mifflin–St Jeor the most reliable of the common equations. It predicts within ±10% of measured RMR for about 70–80% of adults. Errors are larger for very lean, very muscular, older or obese people.
- **Asian and Indian note:** ICMR-NIN (RDA 2020) says the FAO/WHO/UNU equations overestimate BMR in Indians by about 10–12%, and cut predicted BMR by 5% plus a further 5%. In Singaporean Chinese adults, Mifflin overestimated BMR on average, with ±10% accuracy for only 59–67% (Camps 2016). **Implementation:** don't hard-code an ethnic correction. Use Mifflin as the prior and let adaptive TDEE (1.5) correct it. Optionally use the "light" multiplier as the default for desk workers.
- **Sex for equations:** ask "sex used for the estimate" (male or female). If the user picks "prefer not to say", average the two constants (−78) and use the **higher** calorie floor (1.4).

**When body fat % is known (a user-entered DXA/BIA value, or a Navy or RFM estimate the user accepts): Katch–McArdle**

```
LBM = W * (1 - BF/100)
BMR = 370 + 21.6 * LBM
```

Prefer Katch–McArdle only when the BF value comes from a device or a measured circumference estimate. Never feed it a BMI-only (Deurenberg) estimate, which adds nothing beyond Mifflin. When both are available, show Mifflin and use the mean of the two as the prior. This is a conservative design choice.

### 1.2 Activity multiplier → TDEE

`TDEE_prior = BMR × PAL`

| Level (UI copy) | PAL | Who |
|---|---|---|
| Mostly sitting | 1.2 | desk job, little walking |
| Lightly active | 1.375 | desk job plus daily walks, or 1–3 workouts a week |
| Moderately active | 1.55 | on feet a lot, or 3–5 workouts a week |
| Very active | 1.725 | physical job, or hard training 6–7 days |
| Extremely active | 1.9 | athlete, or physical job plus training |

- ICMR-NIN 2020 uses TEE = BMR × PAL, with a **sedentary PAL of 1.4** (down from 1.53) on its own reduced BMR. Reference adults: man 65 kg about 2080 kcal sedentary and 2680 moderate; woman 55 kg about 1660 sedentary and 2125 moderate (DGI 2024, Table 1.6). Use these to sanity-check the UI.
- **Don't double count workouts.** The multiplier already includes planned exercise, so don't add Kinetry workout calories on top by default. If the app offers "eat back exercise calories", add at most 50% and keep it off by default. Workout calorie estimates are rough.

### 1.3 Goal adjustment

Users set a goal: lose, maintain, gain (build muscle), or "just track" (no target shown).

**Lose**: rate as % of body weight per week.
- Options: 0.25% (gentle), **0.5% (default)**, 0.75% (faster). Hard max 1%/week, and don't offer 1% in the UI.
  - Helms et al. 2014 suggest 0.5–1%/week to keep lean mass in trained people. NHS says about 0.5–1 kg/week. NHLBI: 500–1000 kcal/day deficit ≈ 0.5–1 kg/week for people with obesity. For an unsupervised general-audience app, cap below these upper ends.
- `deficit_kcal_per_day = W * rate * 7700 / 7`
  - 7700 kcal/kg is a planning heuristic. It is the metric form of the "3500 kcal per lb" rule, which overstates long-term loss because expenditure falls as weight falls (Hall 2011; Brown et al. 2014). Use it only to set the **initial** deficit. Adaptive TDEE (1.5) handles the slowdown, and the UI must not promise dates.
- Caps: deficit ≤ **25% of TDEE** and ≤ **750 kcal/day**. Then apply floors (1.4).
- **Goal weight floor:** a goal weight can't be below BMI 18.5. If current BMI < 18.5, the "lose" goal is **not offered** (1.4 and section 4).

**Maintain**: target = TDEE (shown as a ±100 kcal band).

**Gain / build muscle**
- Surplus of +5% to +10% of TDEE (about +150 to +300 kcal). Cap at **+15% / +500 kcal**.
- Expected gain ≈ 0.25–0.5% BW per month for trained lifters, up to about 1%/month for beginners. Show it as a soft guide only.

**Rounding and display**: round targets to the nearest 50 kcal. Show "about 2,100 kcal" and avoid false precision.

### 1.4 Floors and caps (calorie safety)

```
sexFloor = 1200 (female) | 1500 (male) | 1500 (prefer not to say)
target   = max(TDEE - deficit, BMR_mifflin, sexFloor)
```

- **Why these numbers:** NHLBI's obesity guideline (cited in AAFP 2000) defines low-calorie diets as 1000–1200 kcal for women and 1200–1500 kcal for men, used under clinical follow-up. Diets under 800 kcal are "very low calorie" and need medical supervision (NHS). A self-guided app should stay at or above the top of the supervised range. Hence 1200/1500, and never below estimated BMR.
- If the floor overrides the requested rate, say so neutrally: *"We've set a gentler pace so your daily target stays at a level that's generally considered safe without professional support."* No red warning styling. Levinson 2017 notes that "too low" warnings can **reward** people with eating disorders, so don't gamify them.
- Users can't type a custom target below the floor. A custom value is clamped and the same neutral note is shown.
- Upper sanity cap for custom targets: 5000 kcal. Above that, ask the user to confirm the value.

### 1.5 Adaptive TDEE (from logs and weight trend)

**Weight trend: EMA**

```
alpha = 2 / (N + 1)        // N = 20 days → alpha ≈ 0.095; N = 10 → 0.18
trend[0] = first weigh-in
trend[t] = trend[t-1] + alpha * (w[t] - trend[t-1])     // missing days: carry trend, skip the update
```

Default N = 20 (smooth; daily water swings of 1–2 kg are common). Show the trend line and dim the raw dots. Copy: "Your trend smooths out day-to-day water changes."

**Observed TDEE** over a window of D days (default 21, minimum 14):

```
intake_avg = mean(kcal on days marked "complete log")     // never count unlogged days as 0
dW         = trend[end] - trend[start]                     // kg
TDEE_obs   = intake_avg - (dW * 7700) / D
```

**Blend with the prior** (so the estimate doesn't jump):

```
confidence = clamp(completeDays / 28, 0, 1) * clamp(weighIns / 10, 0, 1)
TDEE_new   = (1 - confidence) * TDEE_prior + confidence * TDEE_obs
TDEE_new   = clamp(TDEE_new, 0.75*TDEE_prior, 1.35*TDEE_prior)
weekly change in the shown target ≤ ±150 kcal
```

Rules:
- Only recalculate weekly. Require ≥ 14 complete-log days and ≥ 6 weigh-ins in the window. Otherwise keep the prior and say "Not enough data yet". Don't nag.
- Ignore the first 7 days after starting a deficit for TDEE_obs. Early loss is mostly glycogen and water, which makes TDEE look inflated.
- Users mark days "complete" or "partial". Under-logging is the biggest error source, so exclude partial days.
- Re-apply floors (1.4) after every update.
- **Rapid loss flag:** trend loss > **1% BW/week averaged over 3 weeks** → gentle check-in (section 4.4). Weight gain while on a "lose" goal is not flagged as failure.

### 1.6 Protein

| Situation | g per kg per day | Source |
|---|---|---|
| General adult RDA (India) | **0.83** (EAR 0.66) | ICMR-NIN RDA 2020 |
| Mainly cereal-based diet (lower protein quality) | 1.0 | ICMR-NIN RDA 2020 footnote |
| Regular exercise / strength training (app default for active users) | **1.2–1.6** | ISSN 2017: 1.4–2.0 for exercising people; Morton 2018 meta-analysis: benefit plateaus around 1.6 (95% CI up to ~2.2) |
| Losing weight while training | 1.6–2.2 | Helms 2014 (2.3–3.1 g/kg **lean** mass for lean athletes) |

- **Which weight:** if BMI ≥ 25 (or ≥ 23 with the Asian setting), compute protein on a reference weight = the weight at BMI 24.9 (or 22.9) for the user's height. Otherwise a high actual weight inflates the target.
- Defaults: sedentary or "just track" → 1.0 g/kg; lightly/moderately active → 1.2; strength-focused or losing weight while training → 1.6. Upper display cap 2.2 g/kg.
- **Food first.** ICMR DGI 2024 advises against protein supplements for building muscle. Suggest foods (section 5.2), never brands or powders.
- Kidney disease, pregnancy or other conditions → no targets (section 4.5).

### 1.7 Other targets (show as soft guides, not hard goals)

- **Fibre:** at least **25 g/day** (WHO 2023 carbohydrate guideline).
- **Fat:** ≤ 30% of energy, saturated fat ≤ 10% (WHO 2023). ICMR DGI 2024: visible fats and oils about **25–30 g/day**.
- **Added sugar:** < 5% of energy, about 20–25 g/day (ICMR DGI 2024).
- **Water:** adequate intake **2.0 L women / 2.5 L men** of total water a day (EFSA). That includes water from food, so drinks are roughly 70–80% of it. More in heat or with training. Show a simple glasses counter and no penalties.
- **Carbs:** the remainder after protein and fat. No low-carb default.

---

## 2. Body fat estimation without equipment

Show every result as **"estimate ± range"**, for example "about 22% (likely 19–25%)". Prefer methods that use waist, because central fat matters most for health risk.

### 2.1 US Navy circumference method (preferred when the user can measure neck, waist and, for women, hip)

Metric form (cm):

```
male:   BF% = 495 / (1.0324  - 0.19077*log10(waist - neck)       + 0.15456*log10(height)) - 450
female: BF% = 495 / (1.29579 - 0.35004*log10(waist + hip - neck) + 0.22100*log10(height)) - 450
```

These are equivalent to the DoD inch formulas within about 0.3% (male: `86.010*log10(abd-neck) - 70.041*log10(ht) + 36.76`; female: `163.205*log10(waist+hip-neck) - 97.684*log10(ht) - 78.387`, inches) (Hodgdon & Beckett 1984).

- Sites: **neck** just below the larynx; **waist** for men at the navel, for women at the narrowest point; **hip** for women at the widest point of the buttocks. Tape snug, not compressing, relaxed exhale. Average 2–3 readings. The in-app guide needs pictures.
- Accuracy: SEE about **3–4% BF** (Hodgdon & Friedl 1999). Against DXA it **under-reads** by about 5–6 points in young men (Foulis 2023, Front Physiol). It tracks short-term change poorly, so smooth over 4+ weeks.
- Guards: reject if `waist - neck ≤ 0` (men) or `waist + hip - neck ≤ 0` (women). Clamp the result to 3–60% and flag values outside 5–55% as "please re-measure".

### 2.2 RFM, relative fat mass (needs only height and waist; good default)

```
RFM = 64 - 20 * (height / waist) + 12 * sexFemale      // sexFemale = 0 men, 1 women; same units for both
```

- Woolcott & Bergman 2018 (Sci Rep, NHANES, DXA reference): more accurate than BMI, especially in women. Precision (IQR of error) about 4–5 points. Obesity misclassification 9–13% vs 13–57% for BMI.
- Validated in US adults (white, Black, Mexican-American). The authors caution it may not transfer to other groups, so it's **not validated in Indians**. Say "estimate".

### 2.3 Deurenberg (BMI-based; fallback only, when no waist is entered)

```
BF% = 1.20*BMI + 0.23*age - 10.8*sexMale - 5.4          // sexMale = 1 men, 0 women
```

- Deurenberg 1991 (Br J Nutr). Explains about 79% of the variance. Prediction error about **4% BF**. It systematically **underestimates in South Asians**, who carry more fat at the same BMI (Deurenberg's own later work called for ethnic-specific criteria). It can't tell muscle from fat.
- Show it only with the note "rough, based on BMI. Add your waist for a better estimate."

### 2.4 Which to prefer

1. User-entered device value (DXA, BIA scale), labelled with the source.
2. Navy (neck + waist + hip) → ±4.
3. RFM (waist + height) → ±5.
4. Deurenberg (BMI only) → ±6, low confidence.

If Navy and RFM are both available, show their mean with a range that covers both values ± 3. Range half-widths are design choices based on the SEEs above.

### 2.5 Photo-based body fat: **we will not do it**

- There is no validated, open-licensed, on-device model that estimates body fat % from phone photos well enough for individuals. Published research models are trained on small, mostly Western samples. They're sensitive to lighting, clothing, pose and camera, and are rarely available under a commercial-use licence.
- Photo body analysis also invites body checking and comparison, a known risk factor in eating disorders.
- **Decision:** no photo body fat. Optional progress photos only if the user turns them on: private, on device, never analysed, never "before/after" framed. Revisit only if a model is published with peer-reviewed validation (error ≤ 3–4% vs DXA across ethnicities) and a commercial-friendly licence.

---

## 3. Body categories

### 3.1 BMI with Asian and Indian cut-offs

`BMI = W / (H_m)^2`. Setting "BMI cut-offs": **Asian/South Asian (default when locale is India or the user picks South Asian)** or General (WHO). Allow switching.

| Display label (neutral) | General (WHO) | Asian action points (WHO 2004, NICE NG246) | India consensus (Misra 2009; India Obesity Commission 2025) |
|---|---|---|---|
| Below typical range | < 18.5 | < 18.5 | < 18.5 |
| Typical range | 18.5–24.9 | 18.5–22.9 | 18.5–22.9 |
| Above typical range | 25–29.9 | 23–27.4 | 23–24.9 |
| High range | ≥ 30 | ≥ 27.5 | ≥ 25 |

- **Recommendation:** use the **WHO Asian / NICE** points (23 / 27.5) as the default Asian setting. They are internationally recognised and less alarming at 25–27.4. Mention in the info sheet that Indian clinical guidance uses 25 for obesity. Never use the word "obese" in the UI. Use "range" labels.
- Caveats in the info sheet: BMI doesn't separate muscle from fat. Interpret with care for muscular people and adults 65+ (NICE NG246).

### 3.2 Waist and waist-to-height ratio

- **Waist (Indian cut-offs):** men ≥ **90 cm**, women ≥ **80 cm** = higher central fat (Misra 2009; reaffirmed 2025).
- **Waist-to-height ratio:** WHtR = waist / height.
  - 0.40–0.49 healthy central fat
  - 0.50–0.59 increased
  - ≥ 0.60 high (NICE NG246)
  - India 2025 also uses > 0.5. Simple message: **"keep your waist under half your height."**
- WHtR is the **headline metric** in the module: one tape measurement, works across ethnicities, and points to health rather than appearance.

### 3.3 Body fat % ranges

Use two bands, shown as "typical" and "higher". Never show "essential/athlete" bands as targets. Treating very low body fat as a goal is risky.

| Age | Men: above typical | Women: above typical | Source |
|---|---|---|---|
| 20–39 | > 19% | > 32% | Gallagher 2000 upper healthy bound (as tabulated by Maffetone 2017) |
| 40–59 | > 21% | > 33% | Gallagher 2000 |
| 60–79 | > 24% | > 35% | Gallagher 2000 |
| any (Indian "high") | > 25.5% | > 38% | India Obesity Commission 2025 |

- ACE typical non-athlete ranges, for context: women 25–31%, men 18–24%. Below 14% (women) or 6% (men) is dangerously low.
- **Low body fat note:** if an estimate is < 12% (women) or < 5% (men), don't praise it. Show the neutral note: "Very low body fat can affect health. If you're aiming lower, consider talking to a professional."

### 3.4 "Skinny fat" → display as **"Higher body fat at a typical weight"**

Clinical idea: "normal-weight obesity" (De Lorenzo 2006; Oliveros et al. 2014, Mayo Clin / Prog Cardiovasc Dis). The India Obesity Commission 2025 notes people with BMI < 23 can still have excess body fat. **Never use "skinny fat" in the UI.** It can appear only in search keywords and help text: "sometimes called 'skinny fat'".

Rule (all inputs known; skip if any are missing):

```
typicalBMI = BMI in typical range (per selected cut-off set, section 3.1)
centralFat = WHtR >= 0.50 OR waist >= (90 cm men / 80 cm women)
highBF     = bfEstimate >= aboveTypical(age, sex) + 2     // margin because estimates carry ±4
flag       = typicalBMI AND (centralFat OR highBF)
```

Copy (supportive, action-based):
> **Higher body fat at a typical weight (estimate)**
> Your weight is in the typical range, and your waist measurement suggests a bit more fat around the middle. That's common and changes with strength training, staying active and enough protein. Your weight may not move much, so watch your waist and strength instead.

- Suggest: strength plan from Kinetry, protein target (1.6), steps. **Don't** default these users to a calorie deficit. Suggest "maintain / recomposition" (target = TDEE, protein 1.6–2.0 g/kg).
- Track progress by waist and strength, not scale weight.

### 3.5 Body type (somatotypes)

- Sheldon's 1940s ecto/meso/endomorph somatotypes came from discredited ideas about body shape and temperament. There is no robust evidence for prescribing diets by somatotype (NASM: "no robust evidence supports assigning specific diets by somatotype"). Calorie needs follow from size, body composition and activity, all of which the app already measures.
- **Recommendation:** **don't classify users into somatotypes** and never change targets by "type". Replace "Body type" with a **"Body composition snapshot"** card: BMI range, WHtR, body fat estimate ± range, and trend arrows.
- If product wants a "body type" picker for fun: label it "How would you describe your build? (just for you; doesn't change your plan)", with neutral options (slim, athletic, broad, curvy, prefer not to say). Store it locally, use it for nothing, and show an info line saying it isn't scientific.

---

## 4. Safety and wellbeing rules (must-haves)

Tracking apps can feed disordered eating. In Levinson et al. 2017, 73% of MyFitnessPal users with an eating disorder said the app contributed to it. The authors recommend psychoeducation, signposting and screening. They warn that low-calorie warnings can reinforce restriction. Simpson & Mazzeo 2017 found tracking linked to ED symptoms in students.

### 4.1 Age gate (18+)
- Ask for date of birth or year at module start, before any target.
- Under 18: no calorie or weight targets, no body fat %, no deficit. Kind message:
  > "The nutrition targets in Kinetry are designed for adults. Growing bodies have different needs, so we don't set calorie goals for under-18s. You can still use workouts and log meals without numbers. A doctor, dietitian or school health service can help with nutrition questions."
- Under-18 users may still use workouts and a "food diary without numbers" mode. The NHS weight-loss app added an adults-only notice and blocked low-BMI users after advocacy by Beat.

### 4.2 Language and design
- No moral words: never use "good/bad/clean/junk/cheat/guilt-free/sinful" food, "earn your food", "burn off that meal". Use neutral nutrient facts: "higher in protein", "higher in fibre", "fried".
- No red "over budget" states. Over target is shown in the same neutral colour with "above today's target". No streak-loss guilt: streaks are optional, off by default, and a missed day reads "Welcome back", never "streak lost".
- No before/after imagery, no "ideal body" images, no comparisons with other users or leaderboards for weight or calories.
- **Hide numbers option** (Settings → Diet → Display): hide calories (show portions or plate-balance instead), hide weight (log weight blind, show only the trend direction or nothing), hide body fat. Offer it during onboarding too.
- **"Just track" mode:** no targets, no remaining calories, only a food diary and the protein/fibre balance.
- Encourage regular meals. Never suggest skipping meals or fasting for weight loss.
- Weight can be logged as often as the user wants, but suggest "once or twice a week is plenty". No weigh-in reminders by default.

### 4.3 Calorie and goal limits
- Floors and caps from 1.4. No "lose" goal if BMI < 18.5. Goal weight can't go below BMI 18.5.
- Rate options cap at 0.75%/week (internal max 1%).

### 4.4 Gentle flags (non-blocking, at most once per 14 days, dismissible, never with alarm styling)
| Trigger | Message gist |
|---|---|
| Trend loss > 1% BW/week over 3 weeks | "You're losing faster than the pace you picked. Slower changes are usually easier to keep. If you'd like support, a doctor or dietitian can help." Offer to switch to a gentler pace. |
| Logged intake below the floor on ≥ 5 of 7 days | "Your logs have been below your target most days this week. Eating enough helps your energy and training." Helpline link. |
| BMI drops below 18.5 while on "lose" | Switch the goal to maintain automatically and tell the user kindly. |
| User repeatedly lowers the target or edits it below the floor | Show support info once. |

### 4.5 Who gets no targets (suggest a professional instead)
- Pregnant or breastfeeding: no deficit, no targets. "Your needs change a lot during pregnancy and breastfeeding. Please ask your doctor or midwife for guidance." Food logging without targets is still allowed.
- Self-reported eating disorder (current or past), diabetes on insulin or sulfonylureas, kidney disease, other medical conditions affecting diet: show "just track" mode and suggest a professional. Ask this as one optional onboarding question: "Do any of these apply? (optional)". Store it locally only.
- Adults 65+: targets are allowed, but don't default to a deficit, and show a "check with your doctor before changing your diet" line (NICE BMI caution in older adults).

### 4.6 Support and helpline
- Settings → Diet → "Support" (always reachable) and the flag cards link to it:
  - **India: Tele-MANAS 14416** (toll-free, 24/7, MoHFW; several languages).
  - Generic: "If you're worried about your eating, talking to a doctor, dietitian or mental health professional can help."
  - Region-aware extras optional (UK: Beat; US: National Alliance for Eating Disorders helpline). Don't list NEDA's old helpline, which was disconnected.
- Don't make confidentiality claims about helplines.

### 4.7 Disclaimers (copy)
- Onboarding (once, plus Settings): *"Kinetry gives general fitness and nutrition estimates for healthy adults. It isn't medical advice and doesn't diagnose or treat any condition. Talk to a doctor or registered dietitian before big diet changes, especially if you're pregnant, breastfeeding, have a medical condition or a history of disordered eating."*
- On every computed number: an "Estimate" label plus an info icon explaining the method and range.
- Never claim to treat, prevent or reverse any disease (diabetes, PCOS, thyroid, etc.).

---

## 5. Indian context

### 5.1 Meal patterns
- Common pattern: early tea (often with sugar and milk), breakfast (poha, upma, idli/dosa, paratha, bread-omelette), lunch (rice and/or roti, dal, sabzi, curd), evening tea + snack (biscuits, namkeen, samosa, pakora), late dinner (often 8:30–10:30 pm).
- Support **4–6 meal slots**: early tea, breakfast, lunch, evening snack, dinner, other. Users can rename them. Don't assume a 3-meal Western pattern. Treat chai as a frequent, quick-add item, with sugar and milk options.
- Thali and mixed plates: let users log a composite "plate" (2 roti + 1 katori dal + 1 katori sabzi + curd) with household measures: katori (about 150 ml), roti by size (small/medium/large), cup, glass, tablespoon, piece.

### 5.2 Protein sources for vegetarians and eggetarians (food-first suggestions)
Approximate protein. Final numbers must come from the licensed food database (IFCT 2017 / INDB), not this file.
- Paneer (~18 g/100 g), curd/dahi and hung curd, milk (~3.2 g/100 ml), buttermilk
- Dals and legumes: rajma, chana, chole, moong, masoor, toor (~7–9 g per cooked katori); sprouts; besan chilla
- Soy chunks (high, about 50 g/100 g dry), tofu, tempeh
- Peanuts, roasted chana, seeds
- Eggs (~6 g each), egg whites
- Chicken (for non-vegetarians; the module must support veg/egg/non-veg preference filters)
- Tip copy: "Pair dal with rice or roti. Cereals and pulses together improve protein quality." This is ICMR's cereal-pulse guidance.

### 5.3 Oil, ghee and why dish values vary
- 1 tsp oil or ghee ≈ 5 g ≈ **45 kcal**; 1 tbsp ≈ 15 g ≈ **135 kcal** (fat = 9 kcal/g). Home tadka for a family pot often uses 2–4 tbsp, and restaurant dishes far more.
- The same dish can differ **±30–50% or more** in calories with oil, ghee, cream and portion. INDB (Vijayakumar 2024) recipe values come from standard manuals. They don't model added-oil variation or regional versions, and don't correct for cooking yield.
- **Implementation:**
  - Every cooked dish entry gets an "oil level" control (light / medium / rich, defaulting to medium) that adjusts fat by a set amount per serving.
  - Show calories as a **range** ("about 250–350 kcal") when the dish varies a lot, with the midpoint used for totals.
  - Separate quick-adds: "extra ghee on roti/dal (1 tsp)", "butter".
  - Restaurant or outside food defaults to "rich".
- ICMR DGI 2024 limits visible oil to about 25–30 g/day (5–6 tsp). Show this as information, not a rule.

### 5.4 Festival and occasion foods
- Sweets (laddoo, barfi, gulab jamun, jalebi, kheer, halwa), fried snacks (chakli, mathri, namkeen), feasts (biryani, puri-chole) come with occasions: Diwali, Holi, Eid, Pongal/Sankranti, Onam, Navratri, weddings.
- Fasting days (Navratri, Ekadashi, Ramzan): sabudana khichdi, kuttu/singhara puri, fruits; sehri/iftar timing. The meal-slot design must handle pre-dawn and after-sunset meals.
- **Copy rule:** no guilt framing ("damage", "make up for it"). Offer an optional "occasion day" toggle that hides the target bar for that day: "Enjoy the occasion. Your weekly average matters more than one day." Never suggest compensating with restriction or extra exercise.

### 5.5 Data sources (for the food database worker; check licences separately)
- **IFCT 2017** (ICMR-NIN): about 528 raw foods; the national reference.
- **INDB** (Vijayakumar et al. 2024): 1,095 foods + 1,014 recipes, built on IFCT plus UK CoFID and USDA gap-fill. The article is CC BY and code is on GitHub. **The database licence isn't stated in the paper, so verify before bundling.**

---

## 6. Test vectors (for unit tests; values computed with the formulas above)

| Function | Input | Expected |
|---|---|---|
| Mifflin male | 70 kg, 175 cm, 30 y | 1648.75 |
| Mifflin female | 58 kg, 160 cm, 30 y | 1269.0 |
| Katch–McArdle | LBM 56 kg | 1579.6 |
| Navy male (metric) | h 175, waist 85, neck 38 | 16.94% (inch form 17.01%) |
| Navy female (metric) | h 160, waist 75, hip 98, neck 32 | 30.31% (inch form 30.54%) |
| RFM male | h 175, waist 85 | 22.82% |
| RFM female | h 160, waist 75 | 33.33% |
| Deurenberg male | 70 kg, 175 cm (BMI 22.86), 30 y | 18.13% |
| Deurenberg female | 58 kg, 160 cm (BMI 22.66), 30 y | 28.69% |
| Floor | female, TDEE 1500, deficit 400, BMR 1269 | max(1100, 1269, 1200) = 1269 → shown as 1300 (floor applied, so round up) |
| Deficit | 70 kg, 0.5%/wk | 0.35 kg/wk → 385 kcal/day |

Rounding rule: round to the nearest 50, but when a floor was applied, round **up** so the shown target never sits below the floor.

---

## 7. Sources

Energy and macros
- Frankenfield D et al. Comparison of predictive equations for resting metabolic rate in healthy nonobese and obese adults: a systematic review. J Am Diet Assoc 2005. https://pure.psu.edu/en/publications/comparison-of-predictive-equations-for-resting-metabolic-rate-in-/
- Camps SG et al. Estimation of BMR in Chinese: are the current prediction equations applicable? Nutr J 2016. https://pmc.ncbi.nlm.nih.gov/articles/PMC5007802
- ICMR-NIN. Nutrient Requirements for Indians (RDA) 2020, brief note (protein 0.83 g/kg, PAL 1.4, BMR reduction). https://www.nin.res.in/rdabook/brief_note.pdf
- ICMR-NIN. Dietary Guidelines for Indians 2024 (reference energy, oil 25–30 g, sugar, avoid protein supplements). https://www.nin.res.in/dietaryguidelines/pdfjs/locale/DGI24thJune2024fin.pdf
- Jäger R et al. ISSN Position Stand: protein and exercise, 2017. https://www.ncbi.nlm.nih.gov/pmc/articles/PMC5477153/
- Morton RW et al. Protein supplementation and resistance training: meta-analysis. Br J Sports Med 2018. https://pmc.ncbi.nlm.nih.gov/articles/PMC5867436/
- Helms ER, Aragon AA, Fitschen PJ. Evidence-based recommendations for natural bodybuilding contest preparation. JISSN 2014. https://pmc.ncbi.nlm.nih.gov/articles/PMC4033492
- NHLBI obesity guidelines as summarised in: Successful Management of the Obese Patient. Am Fam Physician 2000. https://www.aafp.org/afp/2000/0615/p3615
- NHS. Calorie counting (600 kcal deficit; 2000/2500 kcal reference). https://www.nhs.uk/better-health/lose-weight/calorie-counting/
- NHS. Very low calorie diets (lose about 0.5–1 kg a week). https://www.nhs.uk/live-well/healthy-weight/managing-your-weight/very-low-calorie-diets/
- Brown AW, Hall KD et al. Misestimation using the 3500-kcal rule. Child Obes 2014. https://pmc.ncbi.nlm.nih.gov/articles/PMC4442575
- Hall KD et al. Quantification of the effect of energy imbalance on bodyweight. Lancet 2011;378:826–37. https://doi.org/10.1016/S0140-6736(11)60812-X
- NIDDK Body Weight Planner (dynamic model; adults 18+ only). https://niddk.nih.gov/research-funding/at-niddk/labs-branches/laboratory-biological-modeling/integrative-physiology-section/research/body-weight-planner
- WHO. Updated guidelines on fats and carbohydrates, 2023 (fibre ≥ 25 g). https://www.who.int/news/item//17-07-2023-who-updates-guidelines-on-fats-and-carbohydrates
- EFSA. Dietary reference values: water 2.0 L women / 2.5 L men. https://www.efsa.europa.eu/en/press/news/nda100326

Body composition
- Hodgdon JA, Beckett MB. Prediction of percent body fat for U.S. Navy men / women from body circumferences and height. NHRC 1984. https://apps.dtic.mil/sti/pdfs/ADA143890.pdf · https://apps.dtic.mil/sti/pdfs/ADA146456.pdf
- Foulis SA et al. Body composition changes during military training are not accurately captured by circumference-based assessments. Front Physiol 2023. https://pmc.ncbi.nlm.nih.gov/articles/PMC10282178
- Woolcott OO, Bergman RN. Relative fat mass (RFM) as a new estimator of whole-body fat percentage. Sci Rep 2018. https://link.springer.com/10.1038/s41598-018-29362-1
- Deurenberg P et al. BMI as a measure of body fatness: age- and sex-specific prediction formulas. Br J Nutr 1991; retrospective 2021. https://pmc.ncbi.nlm.nih.gov/articles/PMC8980724/
- Gallagher D et al. Healthy percentage body fat ranges. Am J Clin Nutr 2000. https://pubmed.ncbi.nlm.nih.gov/10966886/ (age bands as tabulated in Maffetone 2017: https://pmc.ncbi.nlm.nih.gov/articles/PMC5523552)
- ACE body fat averages. https://www.acefitness.org/about-ace/press-room/in-the-news/8602/body-fat-percentage-charting-averages-in-men-and-women-very-well-health/
- Oliveros E et al. The concept of normal weight obesity. Prog Cardiovasc Dis 2014. https://mayoclinic.elsevierpure.com/en/publications/the-concept-of-normal-weight-obesity

Categories and cut-offs
- WHO Expert Consultation. Appropriate BMI for Asian populations. Lancet 2004. https://pubmed.ncbi.nlm.nih.gov/14726171
- NICE NG246 (2025). Identifying and assessing overweight, obesity and central adiposity (Asian BMI 23/27.5; WHtR 0.5/0.6). https://www.nice.org.uk/guidance/NG246/chapter/Identifying-and-assessing-overweight-obesity-and-central-adiposity
- Misra A et al. Consensus statement for diagnosis of obesity, abdominal obesity and metabolic syndrome for Asian Indians. JAPI 2009. https://pubmed.ncbi.nlm.nih.gov/19582986/
- Misra A et al. (India Obesity Commission). Revised definition of obesity in Asian Indians living in India. Diabetes Metab Syndr 2025 (BF > 25.5% men / > 38% women; WHtR > 0.5). https://www.cmcendovellore.org/pub/2025/revised-definition-of-obesity-in-asian-indians-living-in-india.pdf
- NASM. The mesomorph diet: coaching beyond body-type labels. https://www.nasm.org/resource-center/blog/nutrition/what-is-a-mesomorph-diet

Safety and wellbeing
- Levinson CA et al. My Fitness Pal calorie tracker usage in the eating disorders. Eat Behav 2017. https://pmc.ncbi.nlm.nih.gov/articles/PMC5700836
- Simpson CC, Mazzeo SE. Calorie counting and fitness tracking technology: associations with eating disorder symptomatology. Eat Behav 2017. https://pubmed.ncbi.nlm.nih.gov/28214452/
- Beat. Media guidelines (avoid numbers, harmful images; signpost). https://beateatingdisorders.org.uk/media-centre/media-guidelines
- Beat. NHS weight-loss app blocks low-BMI users and adds an adults-only notice. https://beateatingdisorders.org.uk/news/beat-campaigners-celebrate-improvement-in-nhs-app
- MoHFW / PIB. Tele-MANAS toll-free 24/7 helpline 14416. https://pib.gov.in/PressReleasePage.aspx?PRID=1866498 · https://jipmer.edu.in/Tele-MANAS

Indian foods
- Vijayakumar A et al. Development of an Indian Food Composition Database (INDB). Curr Dev Nutr 2024. https://pmc.ncbi.nlm.nih.gov/articles/PMC11277795

Not fetched (rate-limited or blocked by a bot check during this research; cited from abstracts or secondary summaries): the NHLBI guideline itself (NCBI Bookshelf NBK2004), the Morton 2018 and Gallagher 2000 PubMed pages. The figures above match their widely cited abstracts.
