# Kinetry privacy policy

> **DRAFT — not published.** To go live, host this text on a page under klabs.in (or another page you control), put its address in Play Console and in the app's Settings → Privacy, and fill in the effective date.

Effective date: [DATE TO FILL IN WHEN PUBLISHED]

Kinetry is made by Kitewise. This policy explains what the app does with your information.

## In short

Kinetry has no account, no ads and no analytics. Kinetry itself uses the internet only to download its own files from GitHub: food data when you tap Download, the 3D view's files by themselves (see Downloads (3D view) below; you can turn this off), and, in copies installed from GitHub, to check GitHub for a newer version when you tap. Copies from Google Play ask the Play Store app about updates (see Updates below). Nothing you log is uploaded: workouts, meals, food photos and camera frames stay on your phone (see the MediaPipe note below).

## What we collect

Nothing. We don't receive your workouts, camera images, settings or anything else.

## The camera form coach

When you use the camera form coach, the camera picture is read on your phone, frame by frame, to find the position of your joints. This uses Google's MediaPipe pose model, which is built into the app and runs on the phone.

- Camera frames are never saved, recorded or sent anywhere.
- What the coach keeps after a set is a summary: the reps or hold time, which reps were flagged, the main cue and a short trace of joint angles. This is saved in your training log on the phone, like any set you log by hand.
- MediaPipe, the Google library that runs the pose model, tries to send usage and performance statistics to Google. Kinetry is built to stop these connections (only downloads from GitHub are allowed), but until that is confirmed on real phones, treat these statistics (app information and performance diagnostics, never camera images) as possibly sent to Google under Google's privacy policy.

## Motion replays (off unless you turn them on)

If you turn on Settings → Camera coach → Save motion replays, Kinetry keeps, for each camera set, the positions of 23 body points and the angles, rep counts and cues the coach worked out, so you can watch the set again as a moving skeleton. No camera picture or video is ever saved. Replays stay on your phone, are not included in Android backup or in the exported log, and are deleted with their set, with Delete all data, or in Settings → Data → Delete all motion replays; the oldest are removed when they pass 50 MB. A replay leaves your phone only if you save it to a file yourself (Save tuning data), and then goes where you choose.

## Spoken cues

Spoken cues (the camera coach's counts and the spoken yoga timer) use your phone's own offline text-to-speech voice; Kinetry never picks a voice that needs the internet. To time its spoken lines, Kinetry asks that voice to say each fixed line once into a temporary file in its own cache, reads how long it is and deletes the file at once; the lengths (not the sound) are kept in the cache. Nothing is recorded from the microphone and nothing is sent. The breath sound is made on the phone from a formula while a hold runs; with Earphone buttons on, the phone passes only your earphone button presses to Kinetry during a workout.

## YouTube videos (off unless you turn them on)

If you turn on Settings → Form videos, you can add a YouTube link of your own to any exercise. Kinetry keeps only the video's 11-character ID (and which exercise it belongs to) in its settings on your phone; like other settings, it is included in Android backup. When you tap the video, it opens in your browser (as a sheet over Kinetry, if your browser supports it, as Chrome does) or in the YouTube app, not inside Kinetry. YouTube (Google) then sees that you watched it, may show ads, and may know who you are if you are signed in there; YouTube's Terms of Service (https://www.youtube.com/t/terms) and Google's Privacy Policy (https://policies.google.com/privacy) apply there, and third parties may serve ads and collect data on YouTube under those terms. Kinetry itself sends nothing: the browser or the YouTube app makes the connection, and Kinetry shows no thumbnails and contains no web view. By opening a video you use YouTube under its terms.

## Downloads (3D view)

The 3D view draws a person from files that Kinetry downloads from its own GitHub releases (github.com and its download servers): a body, a studio light, the moves it plays (small files, about 0.2 MB for a body) and, for Muscles mode, a muscle file (together about 2.8 MB). By default (Automatic 3D downloads on), the body the app preselects (Female; you can change it on the 3D card or in Settings → 3D view) downloads by itself after you first open Kinetry, with no tap, under the rules below, and Kinetry keeps these files up to date by itself: each time you open the app it checks GitHub at most once a day by fetching one small signed list of files, and downloads only files that changed. Every file is checked against that list before use; a file that fails stays unused and the previous one keeps working. Files no longer needed (for example the other body after you switch) are deleted.

- **When:** on any network unless you turn on Wi-Fi only, or Android's Data Saver is on (then it waits for Wi-Fi); automatic downloads also wait while the battery is low. You can turn the automatic downloads off in Settings → 3D view; Kinetry then makes no connection by itself (anything it had queued is cancelled), and downloads only when you tap. After you delete the 3D files in Settings, they download again only when you next open a 3D view. Cancel on a download card holds that download until you tap again.
- **What GitHub sees:** your IP address and the file requested, under GitHub's privacy policy. The request carries a plain `Kinetry` User-Agent, with no app version and no identifiers. Kinetry does not use or store your IP address.
- **Nothing is uploaded.** Settings → 3D view shows the files' size and deletes them.

## Downloads (food data)

The food and body features (in development) use food data (and, if you turn on Photo suggestions, the photo model) that Kinetry downloads from GitHub (github.com and its download servers) only when you tap a Download button that shows the size. The request contains only the file's name and the normal details of any web request, such as your IP address, which Kinetry does not use or store; GitHub handles them under its own privacy policy. Nothing is uploaded. You can choose to download on Wi-Fi only. The data comes from USDA FoodData Central, UK CoFID, Open Food Facts and Kinetry's own recipes (Settings → About → Licences).

## Updates

If you installed Kinetry from Google Play, Kinetry asks the Play Store app on your phone whether a newer version exists. The Play Store app may send your app version and basic device info to Google to answer, under Google's privacy policy. Kinetry itself opens no internet connection for this. After some days an update becomes required; your data stays on your phone either way.

If you installed Kinetry from GitHub, it never checks by itself. Settings → About → Check for updates on GitHub fetches one small file from github.com only when you tap it. GitHub sees your IP address and the app version (in the request's User-Agent, `Kinetry/<version>`), under GitHub's privacy policy. Kinetry never downloads or installs app updates itself; it can open the release page in your browser.

## Food and body (the Food tab)

The Food tab keeps a food diary and, for adults who want them, estimated targets for energy, protein, fibre and water. Everything you enter stays on your phone: your birth year, the sex used for the estimate, height, weight and weigh-ins, waist, neck and hip measurements, body fat values you type from a scale or scan, activity, goal, the foods you log, water, custom foods, favourites and saved plates. Weigh-ins are not written to Health Connect.

- **Not in Google cloud backup.** Food, weight and body data are left out of Android's cloud backup. Android's phone-to-phone transfer can copy them to your new phone when you set it up.
- **The optional health question** ("Do any of these apply?") is kept only as whether targets are on, never which box you ticked, in a file that is never backed up or transferred. On a new phone the app asks again.
- **Under 18:** the app asks for a birth year before showing any number and keeps a food diary without numbers for under-18s.
- **Deleting:** Settings → Food and body → Delete diet data removes the profile, food log, water, weigh-ins, measurements (waist, neck, hip and scale or scan values), custom foods, favourites and plates (downloaded food data stays until you remove it in Downloads). Settings → Data → Delete all data deletes them too.
- These are general estimates for healthy adults, not medical advice.

## Barcode scan

Food → Add food → the barcode button reads a pack's barcode with the camera. Each camera frame is read on your phone and dropped at once; no picture is saved or sent. The number is looked up only on your phone: in your own foods and, if you downloaded it, in the India barcode data from Open Food Facts. A food you add with "Add as my food" keeps the barcode, on your phone only. You can type the number instead of using the camera.

## Food photos (Photo suggestions, Beta, off unless you turn it on)

Settings → Food and body → Photo suggestions (Beta) lets you take a photo of your plate so Kinetry can suggest what it might be. The photo is looked at once on your phone and dropped: it is never saved, never sent, and never added to your gallery. Only the food you pick and confirm is added to your diary. The photo model (TinyCLIP, MIT licence, Microsoft) is downloaded from GitHub only when you tap its Download button, like the food data; you can delete it in the same place.

## What stays on your phone

- **Training log:** your sessions, sets, notes, camera coach summaries and the plans you build.
- **Settings:** units, timers, voice and haptics choices, theme, language and your active plan.
- **Workout in progress:** kept on the phone so an unfinished workout can be resumed.
- **Motion replays (if turned on):** body points and angles of your camera sets, never pictures.
- **Food diary and body data:** see Food and body above; not included in Google cloud backup.

## Health Connect (optional, off by default)

If you turn on Settings → Health Connect, Kinetry asks Android's Health Connect for one permission: to write exercise sessions. Each workout you finish is then written there as an exercise session with its type (strength training, yoga, stretching or interval training), start and end time and title. Nothing else is written, and no camera data.

- Kinetry asks for no read permission and never reads your health data.
- Health Connect keeps the data on your phone. Other apps can read it only if you allow them in Health Connect; their use is covered by their own policies.
- To stop, turn the setting off in Kinetry or take the permission back in Health Connect. Sessions already written stay in Health Connect until you delete them there.

## Android backup

If backup is turned on for your phone, Android may copy your training log and settings to your own Google account backup, and move them to a new phone when you set it up. Google handles that backup under its own privacy policy; we can't see it. The workout in progress and motion replays are left out of backups and phone transfers. Food, weight and body data are left out of cloud backup but can move to a new phone with Android's phone-to-phone transfer; the health question's answer and downloaded food data never move.

## Export and import

When you export your log (JSON or CSV), the file is made on your phone and saved where you choose. Where it goes after that is up to you. The JSON file also holds your food and body data: profile, food log, water, weigh-ins, measurements, custom foods, favourites and plates (never the optional health answer). It holds your weight even with Hide weight on, since Hide weight only changes what the screens show. Import only reads a file you pick.

## Deleting your data

Settings → Data → Delete all data removes every session, set and plan you built from the phone. Your settings stay; to remove them too, clear the app's storage in Android's settings or uninstall the app. A copy in your Google account backup is managed in your Google account and phone backup settings.

## Permissions

| Permission | Why |
|---|---|
| Camera | Only for the camera form coach and the barcode scan, and only when you open one of them. You can use every other part of the app without it (a barcode can be typed). |
| Notifications | Shows the rest countdown while the app is in the background, and the "rest over" alert. |
| Health Connect: write exercise | Only if you turn on Settings → Health Connect: writes each finished workout as an exercise session. No read permission is asked for. |
| Internet | Only to download Kinetry's own files from GitHub: food data after you tap Download, and the 3D view's files by themselves (at most one check a day when you open the app; off in Settings → 3D view). Nothing is uploaded. |
| Network state | Lets a download wait for Wi-Fi when you choose Wi-Fi only, or when Android's Data Saver is on. |

Kinetry also sets an alarm at the end of a rest so the alert arrives on time; this needs no extra permission and sends nothing. It can open Kitewise's other apps in the Play Store app from the More apps screen; the Play Store app does that, not Kinetry.

## Children

Kinetry is meant for adults and is not directed at children.

## Health

Kinetry gives general exercise guidance, not medical advice. It does not diagnose, treat or monitor any health condition.

## Changes

If this policy changes, the new version will be posted on this page with a new effective date.

## Contact

Questions: hello@klabs.in
