# Kinetry design: "Annotated Motion"

The UI spec every screen is built and critiqued against. MUST = hard rule the UI critic checks.


### B1. Concept and mood

> The app is a coach's annotated movement diagram. Warm paper and graphite ink, hairline construction lines, angle arcs and monospaced measurements. One vermilion mark shows the user where to look.
> It feels precise like a draughting table and calm like a yoga studio. It doesn't shout like a gym-bro app.

**Why it isn't generic.** Each item below is a rule the critic checks.
- **No stock photography and no human images at all.** Every figure is a **pose glyph**: a stick figure computed from joint angles and drawn in `Canvas`. The camera skeleton uses the same drawing code, so the illustrations and the live coach look like one system.
- **No default Material purple and no dynamic colour by default.** The palette is a fixed brand palette, so discipline colours stay meaningful. Dynamic colour MUST be off.
- **No gradient hero cards, glassmorphism, neon-on-black, flame streaks or confetti.**
- **Signature details no other fitness app combines:**
  - Monospaced annotations such as `KNEE 92°`, `SET 2/4` and `RPE 8`.
  - Angle-arc progress indicators, which are arcs swept from a vertex like a protractor, not generic rings.
  - Tick-mark rulers used as sliders.
  - A plumb-line rule: a thin vertical line that marks "today" and the active item.
  - Huge condensed numerals that change width on every rep.
- **The tone interprets numbers instead of just listing them.** This follows Gentler Streak, an Apple Design Award winner. Apple's write-up stresses guidance without pushing, showing data with interpretation ("statistics are just numbers"), comparing users only to their own history, and treating a short session as valid. Every chart in this app gets one plain-language sentence. There is no guilt language and no red "missed" days.

### B2. Colour tokens

The contrast ratios below were computed with the WCAG 2.x relative-luminance formula (script run during this research). Body text needs at least 4.5:1. Non-text UI and large text need at least 3:1.

#### Light theme ("Paper")

| Token | Hex | Use | Contrast |
|---|---|---|---|
| `bg` | `#F4F1EA` | App background (warm paper) | — |
| `surface` | `#FBFAF6` | Cards, sheets | — |
| `surfaceSunk` | `#E9E4D8` | Glyph tiles, search field, input wells | — |
| `ink` | `#1B1A17` | Primary text | 15.43 on bg · 16.66 on surface · 13.72 on sunk |
| `inkMuted` | `#57524A` | Secondary text, annotations | 6.87 bg · 7.42 surface · 6.11 sunk |
| `outline` | `#857D6E` | Input borders, focus-free control edges (non-text) | 3.61 bg · 3.90 surface · 3.21 sunk (≥3:1 ✓) |
| `hairline` | `#D6CFC0` | Decorative construction lines and dividers only (never the only boundary of a control) | 1.37 (decorative) |
| `accent` (signature "Plumb Vermilion") | `#C9390E` | Primary button fill, live rep bump, PR stamp, active marker | white on it 5.15 · as text on bg 4.57 · on surface 4.93 |
| `onAccent` | `#FFFFFF` | Text and icons on accent | 5.15 |
| `accentInk` | `#B23310` | Accent-coloured small text and links | 5.52 bg · 5.96 surface · 4.91 sunk |
| `error` | `#B3261E` | Errors (always with an icon and words) | 5.79 bg · 6.26 surface |

#### Dark theme ("Graphite")

| Token | Hex | Use | Contrast |
|---|---|---|---|
| `bg` | `#121211` | Background (graphite, not pure black) | — |
| `surface` | `#1B1B19` | Cards | — |
| `surfaceRaised` | `#262623` | Sheets, sunk wells (dark mode inverts "sunk" to "raised") | — |
| `ink` | `#F1EDE4` | Primary text | 16.04 bg · 14.76 surface · 12.99 raised |
| `inkMuted` | `#ADA799` | Secondary text | 7.82 · 7.20 · 6.33 |
| `outline` | `#7C776C` | Control borders | 4.21 · 3.87 · 3.41 ✓ |
| `hairline` | `#34332F` | Decorative lines | 1.48 (decorative) |
| `accent` | `#FF6A3D` | Primary fill, live bump, PR stamp | 6.59 vs bg (non-text) |
| `onAccent` | `#1A0A04` | Text on accent (dark text, because white on this orange is only 2.85) | 6.78 |
| `accentInk` | `#FF7A52` | Accent text | 7.28 · 6.70 · 5.89 |
| `error` | `#FFB4AB` | Errors | 11.04 · 10.16 · 8.94 |

#### Discipline colours

Each discipline gets a colour, a marker shape and a fill pattern. Colour MUST never be the only way to tell disciplines apart.

| Discipline | Marker | Chart pattern | Light text/line | Light container / on-container | Dark text/line | Dark container / on-container |
|---|---|---|---|---|---|---|
| Strength | ■ square | solid | `#2C4FC7` cobalt (6.10 bg, 6.59 surface, 5.43 sunk) | `#DCE3FA` / `#14266B` (10.80) | `#93ABFF` (8.49 / 7.81 / 6.87) | `#1E2A55` / `#DCE3FA` (10.81) |
| Yoga | ● circle | dots | `#1D7356` jade (5.12 / 5.53 / 4.55) | `#D5EDE3` / `#0C3A2B` (10.30) | `#62CCA4` (9.54 / 8.78 / 7.73) | `#123A2D` / `#D5EDE3` (10.22) |
| Mobility | ◆ diamond | diagonal hatch | `#8F5300` ochre (5.47 / 5.90 / 4.86) | `#F5E3C7` / `#4A2B00` (10.20) | `#F0B04A` (9.83 / 9.05 / 7.96) | `#3D2C10` / `#F5E3C7` (10.66) |
| Cardio | ▲ triangle | horizontal stripes | `#AD1F63` magenta (5.90 / 6.38 / 5.25) | `#F7DBE7` / `#5A0F33` (10.47) | `#F57DB6` (7.58 / 6.97 / 6.14) | `#47182F` / `#F7DBE7` (11.28) |

Discipline text on its own container also passes: light 5.38 / 4.69 / 4.90 / 5.15, dark 6.27 / 6.41 / 7.03 / 5.90.

**Colour rules**
- The accent is **scarce**. It appears at most once per screen region:
  - the primary call to action;
  - the live rep bump;
  - the PR stamp;
  - the flagged joint in camera mode.
  
  It MUST NOT be used for warnings or errors. Error looks a little like vermilion, so errors always carry the Info icon plus words.
- Success is never shown by green alone. A completed set uses the discipline container fill **and** a check glyph.
- Camera coach chrome is **always dark, whatever the theme**:
  - Scrim `#000000` at 72% alpha. Worst case over a white wall this blends to about `#474747`: white text on it is above 8.4:1.
  - Live numerals use `#FFFFFF` with a soft `#000000` 60% halo (amended in M3 fixes: 40% washed out in front of a white wall, screenshot 58).
  - The accent on the near-black chip is 6.83:1.
- Map tokens into `MaterialTheme.colorScheme`:
  - primary = accent, onPrimary = onAccent;
  - surface / surfaceContainer* = surface tokens;
  - outline / outlineVariant = outline / hairline.
  
  Discipline colours, `accentInk`, `surfaceSunk` and `hairline` go in an `ExtendedColors` `CompositionLocal`.

### B3. Typography (all SIL OFL 1.1, bundled in `res/font`, not downloadable fonts)

| Role | Family (exact Google Fonts name) | Why | Licence |
|---|---|---|---|
| Display, headlines, **numerals** | **Bricolage Grotesque** (variable: `opsz` 12–96, `wght` 200–800, `wdth` 75–100; has `tnum`) | Characterful grotesque with ink-trap quirks. The width axis lets numerals go condensed and makes the rep bump animatable | OFL 1.1. https://github.com/ateliertriay/bricolage (OFL.txt) · https://fonts.google.com/specimen/Bricolage+Grotesque/about · https://openfontlicense.org |
| Body and UI | **Instrument Sans** (variable: `wdth` 75–100, `wght` 400–700; has `tnum`) | Crisp and neutral but not Roboto or Inter. A condensed width is available for dense tables | OFL 1.1. https://github.com/Instrument/instrument-sans · https://fonts.google.com/specimen/Instrument+Sans/about |
| Annotations and data labels | **JetBrains Mono** | The "measurement" voice: angles, set counters, chart ticks | OFL 1.1. https://github.com/JetBrains/JetBrainsMono · https://fonts.google.com/specimen/JetBrains+Mono/about |

Ship each family's `OFL.txt` in `assets/licenses/` and list all three on Settings → About → Licences. Implementers MUST check that the actual TTF they bundle exposes `tnum` (Fontsource lists the feature, but notes that availability can vary between files). Compose: `TextStyle(fontFeatureSettings = "tnum")` and `FontVariation.Settings(FontVariation.weight(..), FontVariation.width(..), FontVariation.Setting("opsz", ..))` (needs API 26 or higher; below that, fall back to static weights).

**Type scale** (sp; line height in brackets; letter spacing in em)

| Style | Font | Size (LH) | wght / wdth / opsz | Notes |
|---|---|---|---|---|
| `numeralXL` | Bricolage | 120 (112) | 720 / 75 / 96 | Camera rep count, player rep count. `tnum`. 1 line, auto-size down to 64sp |
| `numeralL` | Bricolage | 72 (72) | 680 / 80 / 96 | Rest and hold timers, `mm:ss`, `tnum` |
| `numeralM` | Bricolage | 40 (44) | 650 / 85 / 48 | Stat tiles, set weight × reps |
| `displayS` | Bricolage | 40 (44) | 700 / 100 / 48 | First run, plan titles, −0.01em |
| `headline` | Bricolage | 28 (34) | 650 / 100 / 28 | Screen titles ("Lower body + hips") |
| `title` | Bricolage | 20 (26) | 600 / 100 / 20 | Card titles, exercise names on detail |
| `titleS` | Instrument Sans | 16 (22) | 600 / 100 | List item names, buttons in dense rows |
| `body` | Instrument Sans | 16 (24) | 400 | Default text |
| `bodyS` | Instrument Sans | 14 (20) | 400 | Secondary text (never smaller for sentences) |
| `label` | Instrument Sans | 15 (20) | 600 | Buttons, chips, tabs. Sentence case, never ALL CAPS |
| `cue` | Instrument Sans | 24 (30) | 650 | The single live camera cue |
| `cueXL` (camera only) | Instrument Sans, wdth 85 | 44 (1.1×), auto-size 30–44, 2 lines max | 700 | The live camera cue and the setup framing line. Read from 2 m: a 20/20 eye resolves about 2.9 mm, and comfortable reading needs 2–3× that; 44sp gives a cap height of about 5 mm on a 420 ppi phone (24sp gave 2.7 mm). Live cues are 2–4-word imperatives (English ≤ 4 words / 24 characters, Hindi ≤ 5 words / 30), checked by `LiveCueLengthTest`. |
| `annotation` | JetBrains Mono | 12 (16) | 500, UPPERCASE, +0.06em | `KNEE 92°`, `SET 2/4`, section headers, chart ticks. Minimum size anywhere in the app is 12sp |

Use sp everywhere (never dp for text). Numerals use `TextAutoSize` (Compose `BasicText(autoSize = ...)`) so that at 1.6× font scale they shrink to fit instead of clipping.

### B4. Shape, spacing and layout

- **Base grid 4dp. Spacing scale:** 4, 8, 12, 16, 20, 24, 32, 48, 64.
  - Screen side margin 20dp on compact widths, 24dp on medium, max content width 640dp.
  - Space between cards 12dp. Space between sections 32dp.
- **Corner scale:**
  - 4dp (glyph tiles' inner grid, ticks);
  - 12dp (chips, inputs);
  - 20dp (cards, sheets' top corners 28dp);
  - full (primary pill buttons, steppers).
- **Signature shape: the "plumb card".** A card with 20dp corners and a 3dp vertical rule inset 12dp from its leading edge, in the discipline colour, running the card's full height. Use it for sessions, plans and history entries. Do not add a coloured top border, gradient or shadow. Elevation is shown by tone only (surface vs bg). Shadows are allowed only on bottom sheets.
- **Markers:** 10dp discipline shapes (■ ● ◆ ▲) drawn in code. They always sit beside a text label.
- **M3 Expressive shape morphing**, used sparingly. If the project's Compose Material3 version exposes `MaterialShapes` / `androidx.graphics:graphics-shapes`, then:
  - the set-complete checkbox morphs square → "cookie" → circle-check;
  - the camera's start button morphs circle → rounded square on recording.
  
  Otherwise, animate corner radius. Nowhere else.
- **Rulers:** tick-mark rulers replace sliders for weight, rest time and plate increments:
  - minor ticks 1dp × 8dp `hairline`;
  - major ticks 1.5dp × 16dp `inkMuted`;
  - selected tick 3dp × 28dp `accent`, with a `numeralM` readout above.

### B5. Iconography

- Use **`material-icons-core` only** (for example ArrowBack, Add, Check, Close, Delete, Edit, Search, Settings, PlayArrow, Info, MoreVert, Refresh, Share, Person, Star). Do NOT add `material-icons-extended`.
- Everything domain-specific is a **custom `ImageVector` or `Canvas` drawing built in code**:
  - discipline markers;
  - dumbbell / plate / kettlebell / mat / timer / camera-flip / voice-cue / framing icons.
  
  Draw them on a 24dp grid, 1.75dp stroke, round caps and joins, no fills except markers, so they match the outlined Material core icons' weight.
- Icons are never the only label on a primary action. Bottom navigation always shows text labels.

### B6. Pose glyphs (the illustration system; no copyrighted images)

- **Model:** 14 points (head, neck, L/R shoulder, elbow, wrist, hip, knee, ankle) computed by forward kinematics from a pelvis root plus joint angles.
  - Segment lengths as a fraction of figure height: torso 0.30, upper arm 0.17, forearm 0.15, thigh 0.245, shin 0.235, neck 0.05; head circle radius 0.065.
  - Each exercise stores 2–4 **keyframes** of angles (for example squat top / bottom) in its data file. No images in the APK.
- **Rendering** (`DrawScope`):
  - 3dp strokes for thumbnails and 5dp for hero glyphs, round caps;
  - limbs in `ink`, the **working segments** (prime movers) in the discipline colour;
  - near-side limbs full opacity, far-side limbs 45% opacity to fake depth;
  - a hairline ground line;
  - a 16dp ruled grid in `hairline` behind it on a `surfaceSunk` tile.
- **Annotation:** each hero glyph shows one key angle: an arc from the vertex joint (radius 18dp, 1.5dp stroke) plus an `annotation` label (`HIP 45°`).
- **Animation:** the hero glyph interpolates between keyframes (angles lerped, not points) on a 2.4s sine ease-in-out loop. With reduced motion, show the first and last keyframes side by side with a small arrow.
- **Reuse:** the same renderer draws the camera skeleton (live points instead of computed ones), empty-state vignettes (savasana for empty history, standing-with-water-bottle for rest), plan collages (3 overlapping glyphs at 60% scale) and the app icon (one squat-bottom glyph with a vermilion hip-angle arc on paper).
- **Generative extra** (SHOULD): History entries can show a "motion trace", the path of the wrist or hip joint across a camera session, drawn as a single 1.5dp line. It is a free and personal illustration.

### B7. Motion

Easing tokens:
- `emphasizedDecelerate` = cubic(0.05, 0.7, 0.1, 1.0)
- `emphasizedAccelerate` = cubic(0.3, 0.0, 0.8, 0.15)
- `standard` = cubic(0.2, 0.0, 0.0, 1.0)

Springs:
- `spatialBouncy` = `spring(dampingRatio = 0.55f, stiffness = 600f)`
- `spatialCalm` = `spring(0.9f, 380f)`
- `dataSpring` = `spring(1.0f, 200f)`. Data never overshoots.

If the Material3 version provides `MotionScheme.expressive()`, use it for component defaults and keep these specs for custom elements.

| Moment | Spec | Haptic |
|---|---|---|
| **Rep counted** (player and camera) | The old number slides up 24dp and fades out (160ms, emphasizedAccelerate). The new one slides in from below (220ms, emphasizedDecelerate). At the same time the numeral scales 1.0 → 1.12 → 1.0 with `spatialBouncy` (about 280ms) and its `wdth` goes 75 → 92 → 75 and `wght` 720 → 800 → 720. A vermilion underline flashes for 300ms | `HapticFeedbackConstants.CONFIRM` (API 30+). Fallback: `VibrationEffect.createPredefined(EFFECT_CLICK)` |
| **No-rep / partial rep** | The numeral shakes horizontally ±6dp, 3 cycles, 240ms. A `NO REP · DEPTH` annotation shows for 1.5s | `REJECT` (API 30+). Fallback: `EFFECT_DOUBLE_CLICK` |
| **Set logged** | The row fills with the discipline container colour, sweeping from the leading edge (280ms, emphasizedDecelerate). The checkbox morphs (B4). The next set row gets the plumb-line rule | `CONFIRM` |
| **Angle-arc / ring progress** (session progress, plan week) | Sweep animates with `dataSpring`. It never overshoots and never loops | none |
| **Rest timer** | The arc depletes linearly in real time. Numerals use `tnum`, so digits never jitter. At 3, 2 and 1 s each digit gets the rep-bump scale only (no width change). At 0 the card morphs back into the next-set card (350ms) | `CLOCK_TICK` at 3, 2, 1; `CONFIRM` at 0 |
| **PR achieved** | A hand-drawn vermilion ellipse draws around the PR number with `PathMeasure` (500ms, emphasizedDecelerate), then a `PR` annotation fades in. No confetti | `CONFIRM` ×2, 120ms apart |
| **Library → Exercise detail** | Shared element: the glyph tile grows into the hero (`SharedTransitionLayout`, 350ms, emphasizedDecelerate). Text fades through (90ms out, 210ms in) | none |
| **Today "Start session" → Player** | Container transform from the session card to full screen, 400ms | none |
| **Bottom nav switch** | Fade-through, 210ms | none |
| **Camera cue change** | The cue card cross-fades 150ms. A cue stays at least 1.5s and is debounced (the same fault must persist ~400ms before it shows) | `TICK` on a new cue only if voice cues are off |
| **Breathing guide** (yoga) | A hairline sine wave scrolls under the pose. A dot rides it, rising 4s on inhale and falling 6s on exhale | none |
| **Motion replay playback** | User-started content, like a video: the skeleton moves only while the user plays it. Opens and autoplays once at 1×; jumps (rep, scrubber) are instant; the count changes with no bump. Playback is silent: no voice, haptics or rep sounds | none |

**Reduced motion:**
- **Trigger:** `Settings.Global.ANIMATOR_DURATION_SCALE == 0`, or the in-app setting Reduce motion = On (default: follow system).
- **When on:**
  - all springs become 120ms `standard` fades or instant changes;
  - no slides, scale bumps, shakes, looping glyphs, scrolling breath waves or path-drawing (the PR ellipse appears fully drawn);
  - shared elements become a 150ms cross-fade;
  - a motion replay opens paused on the first rep's lowest frame (no autoplay). Playing it is still allowed: the user starts it.
- **Haptics** are a separate setting (Off / Light / Full, default Full). Reduced motion does not disable them.

### B8. Screen-by-screen

- **Motion replay** (`ui/replay/ReplayScreen.kt`): always-dark camera chrome; the set's skeleton (the live `SkeletonOverlay`, framed to fit the body over the whole set) on a graphite plate with the 16dp ruled grid; the count (or hold timer) at the top and the cue card at the bottom as they were at the playhead; a scrubber whose only accent is the playhead, with marks that never rely on colour (solid bar: counted rep at its bottom; hollow hatched bar: no-rep; outline diamond: fault cue; ring: switch sides; hatched span: a hold out of form); 56dp previous/next rep, a 64dp white-on-graphite play button, 0.5× · 1× · 2× and a Reps list (used instead of the marks at 1.6× text). TalkBack hears a summary with the title first, the scrubber's position and rep with Next/Previous rep actions, and one line per rep jump.

Navigation: a bottom bar with 4 labelled destinations: **Today · Library · Progress · Plans**. Settings opens from a gear (48dp) in Today's top bar. The camera coach opens from Exercise detail, from the Player (per exercise), and from a card on Today. No FAB.

**Today (home)**
1. Top line in `annotation` style: `SAT 20 DEC · WEEK 3 OF STRONG BASE`. The gear sits at the trailing end.
2. Headline (`headline`) naming today's session ("Lower body + hips"). No "Good morning, champ".
3. **Session plumb card:**
   - a 120dp glyph tile of the first movement on the left;
   - on the right: duration `numeralM` ("42 min"), exercise count, discipline markers with labels;
   - a full-width 56dp accent pill **Start session** inside the card.
4. **Week strip:** 7 columns. Each day has a mono letter and the markers of what was done. Today has the vertical plumb line. Missed days show a hollow tick in `hairline`, never red, and no streak counter shames the user.
5. **Quick start:** 4 discipline tiles (marker + glyph + label), 2×2 grid. In landscape or at font scale ≥1.3 they become a single column of rows.
6. **Form check card:** "Check your squat with the camera" with a small glyph and a camera vector. It leads to the camera setup.
7. **Last session** card with one interpretive sentence, for example "Squat volume up 8% on your 4-week average."

**Library (browse / search / filter)**
- A pinned 56dp search field (`surfaceSunk`, 12dp corners, Search icon, clear button).
- Below it, a horizontally scrolling chip row: All · ■ Strength · ● Yoga · ◆ Mobility · ▲ Cardio · **Filters**. Filters opens a bottom sheet with equipment (multi), body region (multi), level, "Works with camera coach" switch, and a "Show N results" button.
- Active filters show as removable chips under the row.
- **Results:** a 2-column grid of glyph tiles (1:1 `surfaceSunk` tile, glyph, then `titleSmall` name, max 2 lines, then a mono meta line `DB · HIPS · CAM`).
  - At font scale ≥1.3, or below 360dp width, switch to a one-column list: 72dp glyph + text.
- Section headers in `annotation` with a hairline that runs to the edge (`HINGE`, `SQUAT`, `STANDING POSES`).
- **No results:** a small glyph shrug vignette, plus "Nothing matches 'kettlebell flow' with Equipment: Bands." and a **Clear filters** button.

**Exercise detail**
- Back arrow. Title (`title`) under the hero, not in the app bar.
- **Hero:** a full-width glyph on a ruled grid (aspect 4:3), looping between keyframes, with the key angle annotated. A Pause/Play icon button (48dp) controls the loop.
- **Facts row:** discipline marker + label · equipment · primary muscles (text, not a body-map image).
- Segmented tabs: **How · Cues · History**.
  - **How:** numbered steps with mono numbers `01 02 03`, `body` text.
  - **Cues:** 3–6 short imperatives. Cues the camera can check carry a camera vector and the label "Camera checks this".
  - **History:** the last 6 sessions as a sparkline (best e1RM for strength, longest hold for yoga), plus a "View all" link.
- **Sticky bottom bar** (64dp + insets): outlined **Check form** (camera vector) and accent **Add to workout**.

**Workout player (sets, rest timer)**
- Keep the screen on. Landscape is supported for a propped phone.
- **Top:**
  - a segmented tick ruler with one tick per set across the session; done ticks are discipline colour, the current one accent;
  - `annotation` `EXERCISE 2 OF 6`;
  - the exercise name (`title`) with a small glyph;
  - a camera vector button to switch this exercise to camera mode.
- **Current set block:** `numeralM` "60 kg × 8".
  - Weight is set with the tick ruler (snaps to the user's plate increment, default 2.5 kg / 5 lb).
  - Reps use a pill stepper with 56dp − / + buttons.
  - Long-press on ± repeats (and announces each value to TalkBack).
- **Set table:** columns `SET · PREV · KG · REPS · ✓`.
  - Rows 56dp; previous values in `inkMuted`.
  - Completed rows are filled with the discipline container plus a check glyph.
- **Primary:** a 64dp full-width accent **Log set** button in the thumb zone.
- **Rest state:** after logging, the bottom half becomes the rest card:
  - a large angle-arc (240° sweep), `numeralL` countdown;
  - buttons **−15 s**, **+15 s**, **Skip** (48dp minimum);
  - "Next: Set 3 · 60 kg × 8".
  
  An ongoing notification shows the same countdown.
- **Yoga / mobility variant:** the hold timer replaces reps. The big glyph is centred, a "Next pose" preview sits bottom-right, and the breathing guide (B7) shows with mono `INHALE 4 · EXHALE 6`.
- **Cardio variant:** a block bar of work / rest intervals (work = stripes pattern + cardio colour, rest = hairline outline), with a `numeralL` interval timer.
- **Finish:** a summary sheet with total time, volume and PRs (stamp animation), an optional "How did it feel?" 1–5 scale using text labels, and **Save**.

**Camera coach**
- Full-bleed CameraX preview. The chrome is always dark (B2). Edge-to-edge, but controls stay out of gesture insets.
- **Setup phase:**
  - a translucent ghost glyph outline shows where to stand;
  - text: "Prop your phone at hip height, about 2 m away, side-on";
  - a mono chip `VIDEO STAYS ON THIS PHONE`;
  - the framing meter (below);
  - a big 3-2-1 countdown in `numeralXL` once the full body is visible for 1s.
- **Skeleton overlay:**
  - white 4dp strokes with a 2dp black 60% halo (was 40%; see the numerals above), 6dp joint dots;
  - the tracked joint shows its angle arc plus an `annotation` label (`KNEE 87°`) in a scrim pill;
  - the joint behind the current cue turns into an **accent ring + diamond marker**. That is two cues beyond colour, and it is paired with the cue text.
- **Rep count:** top-centre `numeralXL` white with halo, `/ 10` target in 60% white beside it, and the rep-bump motion.
- **The single live cue:** a bottom scrim card (`cue` style, white), with a 2–4 word imperative ("Knees out", "Chest up", "Slower down").
  - Only ever **one** cue at a time.
  - Priority order is safety first, then depth, then tempo.
  - Optional TTS voice speaks the same words.
  - When form is good the card reads "Looks good" in 70% white. It does not disappear, so the layout stays stable.
- **Visibility / confidence hint:**
  - top-right framing meter: 5 vertical segments plus a short text;
  - when landmark confidence drops, the skeleton turns **dashed**, counting **pauses**, and the hint names the problem ("Step back: feet not visible", "Turn side-on", "More light needed");
  - the rep number dims to 40% with a `PAUSED` annotation.
- **Controls:**
  - bottom-left **End** (text button on scrim, 56dp);
  - bottom-right camera flip (custom vector) and voice-cue toggle;
  - all have 56dp hit areas and contentDescriptions.
- **End summary sheet:**
  - reps counted vs flagged;
  - a per-rep bar chart of the key angle (bars below the target depth get the hatch pattern plus a `SHALLOW` label);
  - the most frequent cue;
  - **Save to log** (writes the set into the workout).
- **Permission:** ask for camera only on first entry to the coach, with an explanation screen first. If denied, show an empty state with "Allow camera" (opens settings) and "Log manually instead".

**History / progress**
- Range segmented control **4W · 3M · 1Y**, and a discipline chip filter.
- **Calendar strip:** weeks as rows of 7 cells (20dp). Cells show discipline markers. Tapping a day opens that day's sessions.
- **Charts:**
  - hairline axes, `annotation` ticks, at most 3 light horizontal guides;
  - the last point is emphasised with an accent dot and value label;
  - stacked charts use the discipline **patterns** as well as colours.

  The set of charts:
  - e1RM line per lift;
  - weekly volume bars;
  - minutes per discipline (stacked);
  - camera form score trend.
- **An insight sentence above each chart**, compared only to the user's own history ("Your squat estimate rose 5 kg in 6 weeks").
- Every chart has a "View as table" toggle and a contentDescription that summarises the trend in words.
- **PR list** with the vermilion stamp.
- **Session rows** are plumb cards with the motion trace illustration (B6).

**Plans**
- List of plan plumb cards: plan name (`title`), `annotation` `6 WEEKS · 3×/WEEK`, discipline markers with labels, and a 3-glyph collage.
- **Plan detail:**
  - week accordion (one week expanded at a time);
  - session rows with duration and markers;
  - **Start plan** opens a sheet to choose a start date and training days (7 day toggles, 48dp each).
- **Custom plan builder:**
  - drag to reorder, with accessible "Move up / Move down" custom actions for TalkBack;
  - add from Library picker.
- **Active plan** shows week progress as an angle-arc on its card.

**Settings**
- A grouped list with `annotation` section headers. Rows are 56dp, with switches on the trailing edge.
- Sections:
  - **Training:** **Units** (kg / lb), **Plate increment**, **Default rest**;
  - **Sound & voice** (M-S, critique R11): **Sounds** (cue tones; on), **Voice cues** (on), **Voice detail** (Minimal / Standard / Full; Standard: Minimal is counts and corrections, Standard adds the halfway bell, Full (was Guided) adds breath words and, with hands-free, the session's lines; breath tones moved to Breath guide in G-A), **Cue volume** (80 %, a sheet with a ruler and **Play a sample**; applies to tones and voice, on top of the media volume), **More sound options** (a sheet: **Quiet when the phone is on silent**, off by default; **The phone's voice**, which opens the system's text-to-speech settings; this row lives only here). With Sounds and Voice both off, Voice detail and Cue volume are disabled as whole rows and a line under Voice cues says "Cues are haptic and on screen only." with a **Haptics →** link to Feedback ("Cues are on screen only." when Haptics is Off too). Cue volume 0 is treated as no sound: nothing takes audio focus. Settings saved before M-S keep their Voice choice, and Sounds starts off for anyone who had turned the voice off;
  - **Feedback:** **Haptics** (Off / Light / Full), **Rest is over** alerts;
  - **Guided mode G-A** ([critique](../docs/reviews/) R1–R17): Voice detail is **Minimal · Standard · Full** (Full replaces Guided and keeps its value; Voice off is "sounds only"). **When a set is done**: Auto (holds and blocks start by themselves after a lead-in: the next line, "Get ready", 3-2-1, go; the first lead-in 12 s, later ones 8 s, or the rest's own countdown), Ask (holds wait for Done before the lead-in; Done in a rest skips it), Manual (the default, the player as before). Rep sets never log by themselves: Done (a double tap on the hands-free screen, Log set, or an earphone button) logs the planned numbers marked **hands-free**, listed on the finish sheet before Save. A workout read back after process death or Home never starts anything until Resume. **Breath guide** (its own row: Auto · Real breath · Air · Air + tone · Bell · Off; Auto plays Air on earphones and Air + tone on the speaker, and becomes Real breath only after Rohit's yes (D-B2); Guided users from before G-A keep Bell) with **Pace** 4·6 (default), 4·4, 5·5 or custom (in 3–8 s, out 3–10 s, cycle ≤ 16 s), always with "Breathe comfortably. If the pace doesn't suit you, follow your own breath."; no preset names, no claims. The Air sound plays mixed, without focus, in yoga and mobility holds only, and speech ducks it 8 dB. **Real breath** (recorded CC0 nose breaths, in then out, fitted to the pace on the phone; a different set of takes each hold; matched to Air's level over a whole breath, and to Air + tone's on the phone speaker) plays the same way, ducked 12 dB (it sits in the speech band); a hold whose Real breath can't be ready plays Air for the whole hold, never silence. Below the pace: **Guide the first six breaths only** (off; then quiet, the dot keeps the pace) and **Breath on reps** (off; strength sets with the Full rep count: a breath-out sound 200 ms after the count's number, ducked under speech, on the first 3 reps of a move's first set of 6+ reps). Real breath's voice row (Deeper / Lighter, never Male/Female) shows only once a second voice ships. Settings → Developer (debug builds only) has the **Sound lab**: every candidate take, Alone or Loop at 4·6 / 4·4 / 5·5 / Custom, its stretch (whole and middle), A/B against the Air for this output, Eyes closed, Copy picks; the release build has neither the screen nor the candidates (check_release_strip). Settings → About → Open-source licences lists "Fonts, sounds, the pose model and libraries", with a Sounds row (BigSoundBank, CC0). **More**: Earphone buttons (off until the phone check), Hands-free screen (On the floor / In a pocket, asked on first use), Hands-free screen after 20 s (off), Rep count pace (Normal 2 s down 1 s up / Slow 3 s down). **Hands-free screen**: black, lowest brightness (a window attribute), text dim grey that shifts a few dp each minute; Floor: double tap = Done, 1 s hold = pause, Exit at the top; Pocket: touches ignored, two-finger swipe up unlocks; with TalkBack one node with Done/Pause actions (Floor) or one Unlock node (Pocket). Every spoken guide line also shows (rule 11): under a hold's timer, in the caption strip above the bar, and on the hands-free screen. No new permission, no foreground service: the guide runs only while the player is on screen (R18 stands; G-B screen-off and G-C "Say done" are deferred).
  - **Camera** (show skeleton, mirror preview, keep screen on);
  - **Appearance** (System / Light / Dark), **Reduce motion** (System / On / Off);
  - **Data** (export CSV / JSON, import, delete all, with a confirm dialog);
  - **About** (version, OFL font licences, privacy: "Camera frames are processed on-device and never stored").

**First run**
- Skippable at every step. A maximum of 3 steps after the welcome.
- **Welcome:** the app name in `displayS`, and a glyph that morphs squat → forward fold → lunge (static in reduced motion). One accent button, **Get started**.
- Step 1: "What do you practise?" Multi-select discipline tiles (marker + glyph + label).
- Step 2: Experience (3 options with one-line descriptions), units, and training days.
- Step 3: Camera coach explainer (privacy line and setup diagram). **Do not request the camera permission here.**
- Finish on Today with a suggested first session.

**Empty states** (all use a glyph vignette, one sentence and one action)
- History: resting glyph. "Your first session will draw here." **Start a session**
- Plans: "No plan yet. Plans pace your weeks for you." **Browse plans**
- Library search: see above.
- Camera denied: see above.
- Exercise history tab: "Log this once to see your trend."
- Empty states MUST NOT use the accent anywhere except their single button.

### B9. Accessibility rules (the critic checks all of these)

1. **Touch targets** are at least 48×48dp (`Modifier.minimumInteractiveComponentSize()`), with at least 8dp between adjacent targets. The camera coach and the player's primary actions are at least 56dp.
2. **TalkBack:**
   - every icon-only control has a `contentDescription`;
   - pose glyphs are described ("Figure at the bottom of a squat, hips below knees") or marked decorative where they repeat text;
   - rep count changes are announced through a polite live region ("Rep 7");
   - no-rep and cue changes are announced once, never spammed (same debounce as the visual);
   - set rows merge into one node ("Set 2, 60 kilograms, 8 reps, done").
3. **Font scale 1.6×** (and nonlinear scaling on Android 14 and later):
   - no clipped or truncated critical text;
   - grids switch to lists at 1.3× or above;
   - numerals auto-size;
   - the bottom bar keeps labels (they wrap to 2 lines or shorten, never become icon-only);
   - test at 1.0, 1.3 and 1.6×, and at display size Largest.
4. **Colour is never the only signal:**
   - disciplines have marker shape + label + chart pattern;
   - completed sets have fill + check glyph;
   - camera faults have a diamond marker + text + dashed skeleton for low confidence;
   - errors have an icon + text.
5. **Contrast:** body text at least 4.5:1, large text and UI boundaries at least 3:1 (B2 tables). Any new token MUST come with a computed ratio.
6. **Dark mode** is a full first-class theme (B2), and follows the system by default. The camera chrome is always dark.
7. **Motion:** honour reduced motion (B7). Nothing flashes more than 3 times a second.
8. **Haptics** are always paired with a visual or audio signal, and can be turned off.
9. **Timers** can be paused, extended (+15 s) or skipped. Nothing auto-advances the user without a visible countdown.
10. **Focus and keyboard:** logical traversal order (top to bottom, start to end) and a visible focus indicator (2dp `ink` outline with 2dp offset).
11. **Voice cue text** always matches the on-screen cue text word for word. The spoken yoga timer (M-V) keeps this by showing each spoken line as a caption in the hold's annotation line (under the timer, accent ink) while it is said and 1.5 s after; lines that only mark time (halfway, 10 s left, breath words) appear there too.

### B10. Critic checklist: instant fails

- Default Material purple / teal, dynamic colour on, or Roboto as the visible typeface.
- Any photo, stock illustration, emoji-as-illustration, or third-party icon pack beyond `material-icons-core`.
- More than one accent-coloured element competing in the same viewport region.
- A generic circular progress ring where an angle-arc or tick ruler is specified.
- Text smaller than 12sp, or any text token without a contrast ratio of at least 4.5:1 for body.
- Status shown by colour only.
- More than one live cue on the camera screen at once.
- Guilt or shame copy ("You missed 3 days!"), streak flames, or confetti.
- Motion that still plays with reduced motion on.

### Sources consulted

- App-name checks: Google Play listings for Formwise (com.formwise), Repkind (com.repkind.app), Stance AI Workout Coach, MoveCue, Loadcue, FormOwl and FormLog; App Store listings for Repose (Netrin, Health & Fitness), FormFix, FormCoach, FlexCue, Posely, TrueCue, Lift Yoga, movewise; appgoblin listing for "PlumbLine: Level & Plumb"; Sequoia, CB Insights and Crunchbase pages for Arcwise; App Store listings for Medline apps.
- Design: Apple Developer "Behind the Design: Gentler Streak" (developer.apple.com/news/?id=3m0ht22s); Apple Design Awards 2024 page; Android Developers "Material 3 Expressive design language" (developer.android.com/design/ui/wear/guides/get-started/design-language); a Material Expressive design-kit summary (cdn.jsdelivr.net, @wrongstack/core design-kits/material-expressive/KIT.md).
- Fonts: Fontsource pages for Bricolage Grotesque and Instrument Sans (licence, axes, `tnum`); the ateliertriay/bricolage, Instrument/instrument-sans and JetBrains/JetBrainsMono GitHub repos.
