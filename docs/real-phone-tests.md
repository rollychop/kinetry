# Real-phone checks for the camera coach

The camera coach is tested on the build machine with synthetic landmarks (core's `SyntheticPose`
through the app's real frame pipeline) and Robolectric screenshots with a stand-in for the camera
picture. These checks need a real phone. Run them on the debug APK from the latest prerelease and note
the phone, Android version and result beside each.

Turn on **Settings → Camera coach → Show performance** for the numbers below.

## Phones

- One low-end phone (4 GB RAM or less, e.g. a Snapdragon 4-series or Helio G-series from 2021–2023).
- One mid-range or flagship phone.
- One phone where the camera app shows a 16:9 or 20:9 preview, so FILL_CENTER crops the sides.

## Checks

| # | Check | How | Pass when |
|---|---|---|---|
| 1 | **Frame rate on a low-end phone** | Squat coach, back and front camera, 2 minutes each. Read the overlay. | 15 fps or more, detection under 60 ms on average; the skeleton keeps up with a normal-speed squat. |
| 2 | **Frame rate on a fast phone** | Same as 1. | 25 fps or more; the overlay never shows more than 30 (published states are capped at 30 a second). |
| 3 | **Battery and heat over 10 minutes** | Full charge, screen at 50% brightness, coach open for 10 minutes of squats and holds. Note battery % before and after, and whether the phone gets hot to hold. | Under 8% on the low-end phone; no thermal warning; frame rate in minute 10 within 20% of minute 1. |
| 4 | **Thresholds tuned on real reps** | 3 people, 10 reps each of squat, push-up, lunge, glute bridge and jumping jack, filmed as the setup line says; count by hand at the same time. Note every miss and every false count. Repeat with deliberately shallow reps. | Counted reps match the hand count within 1 per 10; shallow reps are flagged `NO REP · DEPTH` at least 8 times in 10. Change `CoachThresholds` only with the numbers from this check. |
| 5 | **Holds** | Plank (forearm and high), tree pose both legs, warrior II both sides, 30 s each. | The timer counts only while in the pose; tree and warrior show the right side, and "Switch sides" appears once after the first side. |
| 6 | **Front and back camera mirroring** | Front camera with Mirror preview on, then off; then the back camera. Raise your left arm each time. | The skeleton sits on your body in all three; with mirroring on, the preview moves like a mirror; left/right cues (yoga) name your real left and right in all three. |
| 7 | **Landscape** | Rotate the phone during a set (auto-rotate on). Then turn it 180° from landscape to reverse landscape, and open the coach already in landscape. | The preview, skeleton and angle pill stay aligned after every turn, the 180° one included (the person is never upside down); counting continues. The side rail keeps your knees and feet clear. |
| 8 | **Framing and light** | Start too close, then with feet out of frame, then side-on for a front-view move, then in a dim room. | The ruler shows the missing part hollow and the text names it ("Step back: feet not visible"), then Turn side-on / Face the camera / More light needed; the ruler is never full while PAUSED; the skeleton turns dashed while tracking is lost. |
| 9 | **TTS voices present** | Phone language English, then Hindi (app language Hindi). Voice cues on. | Cues are spoken with the phone's offline voice, word for word what the card says, never queued behind each other, and music ducks while speaking. With no Hindi voice installed, the setup card says cues are spoken in English and the English words are spoken. |
| 10 | **Voice and haptics off** | Turn voice off from the coach's toggle, then Haptics → Off in Settings. | Nothing is spoken after the toggle; no vibration with haptics off; the screen still shows every cue. |
| 11 | **TalkBack** | TalkBack on, do 3 reps and one shallow rep. | "Rep 1", "Rep 2", "Rep 3" are announced once each; each new cue is announced once; End, camera flip and voice have names. |
| 12 | **No network traffic** | Install, open every screen, run the coach for 5 minutes. Then `adb shell dumpsys netstats detail | grep -A3 <app uid>` (uid from `adb shell dumpsys package in.klabs.kinetry.debug | grep userId`), or watch a proxy. | Zero bytes for the app's uid. The merged manifest has no INTERNET permission (CI checks this); this confirms MediaPipe's metrics transport sends nothing. |
| 13 | **Permission flow** | Fresh install: open the coach from Today, deny; open again; allow from settings; come back. | First entry shows the explainer, then the system prompt; after a denial the empty state offers Allow camera and Log manually instead; returning from settings with the camera allowed opens the coach. |
| 14 | **Can't start** | On a phone without a front camera (or with the camera in use by another app). | The coach switches to the camera there is, or shows "The camera coach can't start" with Log manually instead. |
| 15 | **Save to log** | One set from Today, one from the exercise page, one from a workout's camera button. | Today/exercise: a one-set session appears in Progress with the camera source; workout: the set lands in the set being logged and is saved with the workout. |
| 16 | **Screen stays on from a workout** | Start a workout, open the camera coach from the player, do a set and add it; wait at the rest timer for 2 minutes with the screen timeout at 30 s. | The screen never sleeps in the coach or back in the player. |
| 17 | **Close while the model loads** | Open and close the coach 10 times quickly (before the skeleton appears), watching memory in Android Studio's profiler. | No crash; memory returns to where it started (no pose model left loaded). |
| 18 | **No voice engine** | A phone (or profile) with no text-to-speech engine, voice cues on. | The setup card says voice isn't available; each new cue gives a tick on the phone instead. |
| 19 | **Double tap on Save** | Finish a set and double-tap Save, from Today and from a workout. Also double-tap Close and Discard. | Exactly one screen closes: Today or the workout stays, and the set is saved or added once. |
| 20 | **One bad first frame** | Start the coach with the lens covered, or with another app loading the CPU, then uncover it. | The coach carries on to setup once frames come; it never sticks on "can't start". |
| 21 | **Release build** | Install the shrunk release APK, open the coach and count 3 squats. | The model loads and counts as in the debug build. |
| 22 | **Motion replays** | Settings → Save motion replays on. A 1-minute squat set and a 30 s plank, front and back camera; then a 30-minute set on a 2 GB phone. Watch each from the summary and from the session. Settings → Data shows the size. | Real size under 0.2 MB a minute (note the number and the MediaPipe jitter it implies); coach frame rate within 1 fps of the same set with replays off; the replay's reps, no-reps and cues match the live set; scrubbing and 2× stay smooth on the 2 GB phone; no file is left after Discard. |
| 23 | **Coaches for the new moves** | 2 people, 10 reps each, counted by hand, as the setup line says, with deliberately shallow reps after: single-leg RDL (each leg, side-on), crunch, reverse crunch, lying leg raise, V-up, donkey kick (each leg) and decline push-up (side-on, phone on the floor), dumbbell front raise (side-on, standing), jump lunge (side-on), sumo squat and side lunge (each side) facing the phone, side-lying leg raise (each side, lying across the picture facing the phone). | Counts within 1 per 10 and each side's tally right; shallow reps flagged at least 8 in 10. Note the key angle at the bottom of real reps (motion replays' CSV) beside the thresholds in `CoachThresholds` (hinge, lyingCore, kick, frontRaise, sumo, sideLunge, sideLegRaise, lunge.jumpRest); the crunch (25° shoulder lift), side-lying raise (35° lift) and face-on sumo squat (115° knee) are the ones most likely to need tuning. |
| 24 | **New moves: no false counts** | With each coach from 23 open: walk past the phone side-on, walk toward it, stand and chat for 30 s, kneel down and get up. For the RDL, bend down on both feet; for the side lunge, do a wide squat; for the leg raise and donkey kick, stand and lift a leg. | No rep and no no-rep counted; "Get into position" shows while not in the start posture. |
| 25 | **New holds** | Thunderbolt pose, reverse tabletop and raised leg pose (legs at about 30°), 30 s each, side-on with the phone low, each facing both ways. | The timer runs only in the pose; a glute bridge top is not taken for reverse tabletop; MediaPipe keeps the folded knees of thunderbolt pose tracked (note if the knee angle jumps). |
