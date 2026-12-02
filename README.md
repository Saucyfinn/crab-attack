# Crab Attack

A small phone-friendly beach game. Use touch gestures to shoo crabs away with a towel and protect your sandcastle. No shooting or complicated controls.

## Play

Open `index.html` in a browser. Tap **Let's play**, then swipe across approaching crabs, or swing your towel like a golf club. Three crabs getting through ends the game. After each short round, tap **Build & next round** to grow your sandcastle and restore its hearts. The tide never stops: after 24 designed rounds across three beaches, the beaches come round again, tougher each time. Your best round is shown on the start screen.

Wet sand in round 2 makes crabs move twice as fast, and round 6 is a pop-up round where crabs burrow up at random and only accurate taps catch them. Later rounds bring bigger hordes, jumpy crabs and armoured crabs that need stronger towel tricks. Use the pause button to take a break; switching apps also pauses the game.

No installation, dependencies, or build step required. For a local server, run `python3 -m http.server 8000` and visit http://localhost:8000. On a phone, host this file with an HTTPS static web host or use a reachable local-network server.

## PC web app

The same `index.html` is an installable web app for Windows, macOS and Linux. Serve the folder over HTTP or HTTPS (for example `python3 -m http.server 8000`, then open http://localhost:8000), and in Chrome or Edge use **Install the app** on the start screen or the install icon in the address bar. It then opens in its own window and works offline: `sw.js` caches the page, `manifest.webmanifest` and the icons in `icons/`, and refreshes them in the background so updates appear on the next launch. Change `CACHE` in `sw.js` to drop old caches.

On a PC the board keeps its portrait shape, centred on a sea backdrop, and draws at the screen's real resolution. Play with the mouse: click to snap, drag to sweep, swing and release to whip. Keys: **Space** or **P** pauses, **M** mutes, **H** opens the guide, **Enter** starts. Text says "click" instead of "tap" when a mouse is in use.

The iOS and Android apps only bundle `index.html`; the web app files are ignored there.

It is hosted on Cloudflare at https://crab-attack.hvrdfbj65m.workers.dev as a static-assets Worker (`wrangler.jsonc`), with the ad attribution routes in `worker/index.js` (see **Ad attribution**). `.github/workflows/cloudflare.yml` publishes it automatically whenever the web app changes on `main` (after the tests pass), or on demand from **Actions → Cloudflare → Run workflow**; it needs the `CLOUDFLARE_API_TOKEN` (from the **Edit Cloudflare Workers** token template) and `CLOUDFLARE_ACCOUNT_ID` repository secrets. To publish by hand instead, run `npx wrangler deploy` from the repo root. The Worker is also connected to Cloudflare's Git integration (Workers Builds): pushes to other branches get a preview link (`npx wrangler preview`, enabled by the `previews` block in `wrangler.jsonc`), while its builds of `main` only run `npx wrangler versions upload`, so the GitHub workflow stays the one thing that puts `main` live. `.assetsignore` allows only the page, manifest, service worker and icons to be uploaded, so the rest of the repo stays private.

## iOS app

Open `ios/CrabAttack.xcodeproj` in Xcode, pick an iPhone simulator or your iPhone, and press Run. The app shows the game full-screen in a web view and bundles the repo's `index.html` directly, so changes to the game appear on the next build. To run on a physical iPhone, choose your team under **Signing & Capabilities**. The project is generated from `ios/project.yml` with [XcodeGen](https://github.com/yonaskolb/XcodeGen); run `xcodegen` in `ios/` after editing that file.

### Releasing to App Store Connect without a Mac

`.github/workflows/app-store.yml` archives the app on a GitHub-hosted Mac, signs it with cloud-managed certificates and uploads it to App Store Connect. It runs on every push to `main` that changes `index.html` or `ios/`, or on demand from **Actions → App Store Connect → Run workflow**. The workflow run number becomes the build number. It needs three repository secrets from an App Store Connect API key with the Admin role (**Users and Access → Integrations → Team Keys**): `ASC_KEY_ID`, `ASC_ISSUER_ID` and `ASC_PRIVATE_KEY` (the contents of the `.p8` file). Before building, `ios/check_asc_key.py` checks that App Store Connect accepts the key and has the app record, and says which secret to fix if not. A second job, on a cheaper Linux runner, then waits for Apple to process the build (usually 5–30 minutes) and adds it to the TestFlight internal testing group **Internal Testers**, creating the group the first time; set the `TESTFLIGHT_GROUP` repository variable to use another internal group. Add yourself to the group once (**TestFlight → Internal Testers → Testers +**) and each new build appears in the TestFlight app on your iPhone. Internal testing needs no beta review. Builds also go to the external group **Public Testers** (or the `TESTFLIGHT_EXTERNAL_GROUP` variable; `off` turns it off), which has a public TestFlight link anyone can join. Each build gets "What to Test" from its PR title and is submitted for beta review. Apple reviews the first build of each version, usually within a day. External testing waits until the app's **TestFlight → Test Information** is filled in (description, feedback email, privacy policy URL and review contact); until then the job skips it with a warning. The privacy policy is `privacy.html` and the support page is `support.html`, both published with the web app at https://crab-attack.hvrdfbj65m.workers.dev/privacy.html and https://crab-attack.hvrdfbj65m.workers.dev/support.html. `ios/asc_key.sh` prepares the key for both jobs and `ios/asc.py` holds the shared App Store Connect API code.

### Full game

The iPhone app is paid for up front (set its price in App Store Connect → **Pricing and Availability**) and plays every round: the Swift wrapper injects `window.crabFullGame` and the page never locks. Version 1.3 dropped the old **Unlock all rounds** in-app purchase (`com.saucyfinn.CrabAttack.fullgame`), so everyone who has the app gets every round. On the web and Android round 1 is a free taster: its end says the full game is in the iPhone app (and links to it once `APP_STORE_URL` in `index.html` is set) and offers to play again from round 1. Pull requests that touch the game or `ios/` are compiled on a GitHub-hosted Mac by `.github/workflows/ios-build.yml`.

The iPhone app also uses Game Center (`GameCenter` in `CrabAttackApp.swift`, with the entitlement in `ios/CrabAttack/CrabAttack.entitlements`). It signs the player in when the app opens and injects `window.crabGameCenter`. At the end of each round, cleared or lost, the page sends the run's score to the **High Score** leaderboard (`com.saucyfinn.CrabAttack.highscore`) along with the achievements it has earned: **Crablet** (`first_game`) for finishing a first round, and **Crabster** (`score_500`), **Crabzilla** (`score_2000`) and **Mega Crab** (`score_5000`) for reaching 5,000, 15,000 and 25,000 points in one run (the IDs were named before the thresholds were set). Bots reach about 8,500 points by the end of Sunny Bay, 17,000 by the end of Rocky Point and 25,000 by the end of Night Tide. The Game Center access point shows in the bottom-left corner of the start screen only. On the web and Android nothing is sent. The App Store workflow archives the app unsigned, then signs it ad hoc with the entitlements so the export keeps Game Center when it signs the app for the App Store.

## Seasonal editions

The beach dresses up by itself at two times of year, by the player's device date, and goes back to the standard beach afterwards, so no update is needed to switch it on or off. Rounds, hordes and saved progress are the same in every edition. `editionFor()` in `index.html` picks the edition.

- **Halloween, 15–31 October:** Pumpkin Bay, Skull Rock and Haunted Tide under a dusky purple sea, Halloween round names, a witch's hat on every crab (the king crab's replaces his crown), glowing jack-o'-lanterns along the beach, bats over the water, an orange castle flag, and seven Halloween prizes on the first beach (witch's boots, coffin, cauldron, bat umbrella, broomstick, graveyard fence, jack-o'-lantern), each blocking crabs exactly like the prize it replaces.
- **Christmas, 1 December – 6 January:** a Kiwi summer Christmas with Pōhutukawa Bay, Boxing Day Point and Silent Night Tide, Christmas round names, Santa hats on every crab (the king crab's replaces his crown), pōhutukawa in flower, fairy lights and a star on the sandcastle, and seven Christmas prizes on the first beach (paper crown, Santa's sleigh, pressie sack, inflatable reindeer, barbie, tinsel windbreak, pavlova).

To see an edition at any time, add `?halloween`, `?christmas` or `?standard` to the address (`?nohalloween` and `?nochristmas` also give the standard beach); `window.crabEdition` set to `'halloween'`, `'christmas'` or `'standard'` overrides both. Both editions are in version 1.3.

## Ad attribution

The game reports two anonymous funnel events to the Worker so ad campaigns can be measured: `first_open` (once per device) and `round_cleared` (with the round). The Worker still accepts the `purchase` event from before the app was paid up front, but nothing sends it. `track()` in `index.html` sends them with the platform, the difficulty and any campaign tags the web player arrived with (`utm_source`, `utm_medium`, `utm_campaign`, `utm_content`, `utm_term`, `gclid`, `fbclid`, kept in `localStorage` from the landing link). The website posts to its own `/api/event`; the apps load the page from a file, so they post to the live site, and nothing is sent from `localhost`. No IP address, device ID or account is stored, and nothing links one event to another.

`worker/index.js` handles `POST /api/event` and stores each event in the `crab-attack` D1 database (tables in `migrations/`, with the country added from Cloudflare). Every other request goes straight to the static files (`run_worker_first` in `wrangler.jsonc`).

For iOS install ads on Meta and Google, the app uses SKAdNetwork: `ios/project.yml` lists both networks under `SKAdNetworkItems`, and `Attribution` in `CrabAttackApp.swift` sets the conversion value as the player goes (1 opened, 1 + n cleared round n up to 40; coarse values low once opened, medium after a round and high once the first beach is cleared). Apple sends install postbacks to the ad networks, and a copy to the Worker (`NSAdvertisingAttributionReportEndpoint`), which stores it in `postbacks`. Without Meta's or Google's SDKs their dashboards don't break installs down by conversion value, but the Worker's copies do. The app doesn't use the advertising identifier or ask to track, so App Store Connect's privacy answer is **Product Interaction**, used for **Analytics**, not linked to the user and not used for tracking.

The `crab-attack` D1 database is set in `wrangler.jsonc`. The Cloudflare workflow applies new migrations before each deploy, so `CLOUDFLARE_API_TOKEN` also needs **Account → D1 → Edit**. To test locally, run `npx wrangler d1 migrations apply crab-attack --local` and `npx wrangler dev`. To read the numbers:

```sh
npx wrangler d1 execute crab-attack --remote --command "SELECT utm_source, utm_campaign, event, platform, COUNT(*) FROM events GROUP BY 1, 2, 3, 4"
```

## Android app

Open the `android/` folder in Android Studio and press Run. Like the iOS app, it shows the game full-screen in a WebView and bundles the repo's `index.html` at build time. Like the iPhone app, it's the full game: it adds `window.crabFullGame`, so every round plays (only the web version stops after round 1). If it goes on Google Play, set it as a paid app like the iPhone one, or the full game is free there. From the command line: `cd android && ./gradlew assembleDebug` builds `app/build/outputs/apk/debug/app-debug.apk` (Java 17+ is required; Android Studio's bundled runtime works). Minimum Android version is 8.0.

## Crab Attack AR

An AR game in the style of Spitball AR: your sandcastle stands on your real floor or table and crabs scuttle in round your furniture.

- **iPhone: a separate app with its own Xcode project.** Crab Attack AR lives in `ios-ar/`: open `ios-ar/CrabAttackAR.xcodeproj` (its only scheme is CrabAttackAR). It has its own bundle ID (`com.saucyfinn.CrabAttackAR`), home-screen name, icon and App Store record, and only installs on iPhones with ARKit (`UIRequiredDeviceCapabilities`). Crab Attack's project in `ios/` doesn't include it. `.github/workflows/ios-ar-build.yml` builds it for pull requests. `.github/workflows/app-store-ar.yml` uploads it to App Store Connect and TestFlight with the same API key and release scripts as Crab Attack. To turn it on, create the app record in App Store Connect (Apps → + → New App, bundle ID `com.saucyfinn.CrabAttackAR`), then set the `CRAB_AR_APP` repository variable to `on`. Its icon is Crab Attack's crab inside camera viewfinder corners, with an AR badge.
- **Android: inside the Crab Attack app.** The start screen shows **🦀 Play in AR** on phones that can run ARCore (`window.crabARNative`). The web game has no AR.

**Landing page and pausing.** The iPhone app opens on a landing page like the beach game's start screen. It has a 🦀 header, a difficulty picker (Sunbathing, Beach sports, Lifeguard) and a towel picker with Reach, Width and Power bars. **Let's play** becomes **Continue · Round N** when a game was left part-way, with **Start over** under it. A best-score line sits at the bottom, 📳 turns vibration on and off (the AR game has no sounds yet), and **?** opens a how-to guide. Each difficulty keeps its own best score, best round and saved game. In the game, **Ⅱ** pauses with **Resume**, **🏠 Home page** and **Start over**. On Android the beach game's start screen is the landing page: the AR game uses the difficulty and towel picked there, and **🏠 Home page** goes back to it.

Difficulty scales crabs per surge, the gap between surges and crab speed: Sunbathing ×0.75, ×1.4, ×0.85; Lifeguard ×1.1, ×0.85, ×1.05. Towels set how far from the phone a swat reaches, how wide it hits, and how hard: Beach towel 2.5 m, 40 pt; Pool towel 3.5 m, 28 pt; Bath sheet 2 m, 56 pt; Wet towel 2.2 m, 38 pt, and one swat clears a shell crab.

**Prizes.** As in the beach game, each cleared round wins a prize: jandals, sun lounger, chilly bin, beach umbrella, boogie board, windbreak, picnic hamper. From 1 December to 6 January it's the Christmas set instead (paper crown, Santa's sleigh, pressie sack, inflatable reindeer, barbie, tinsel windbreak, pavlova), and the prize comes in a Christmas cracker: drag across it, or tap **Pull!**, to open it. Before a round, tap a prize in the tray, then tap the floor to put it there as a 3D object. A crab that walks into it is held up for a moment (half as long for kings), once per prize. Each prize wears out after its uses, 3 to 9 crabs as in the beach game. Prizes still in the tray are kept with the saved game; **🏰 Move** and leaving put ones on the floor back in the tray. The beach game's prize card also opens a cracker at Christmas.

**How it plays.** Point the phone at the floor or a table and tap to build the castle (a table gets a small tabletop beach, 35% size). The side of the castle away from you is the sea. Before each round, walk round so the phone can see the room; the crabs' map of your furniture builds itself in the background (**🏰 Move** builds the castle somewhere else). Swipe across crabs to swat them with your towel, as in the beach game, or flick up to throw: harder goes further, a sideways flick curves the throw, and a white ring shows where it will land while your finger is down. Crabs you can't see get a 🦀 marker at the edge of the screen pointing the way to turn (👑 for a king, with a count when several are together), and a wave starting out of view says which way it's coming from ("Crabs coming from behind you!") with a buzz. Three crabs reaching the castle ends the game; **Retry round** or **Start over**.

| Round | Crabs | New |
|---|---|---|
| 1 Beach day | 3 surges × 4 | jandals |
| 2 Incoming tide | 3 × 5 | wet sand: faster crabs |
| 3 Both sides | 4 × 5 | shell crabs (two hits), beach ball (bounces twice, through up to three crabs) |
| 4 Crab parade | 4 × 6 | jumpy crabs hop sideways |
| 5 Diving crabs | 5 × 6 | king crabs (five hits), water bomb (splashes everything within 25 cm, 4 s recharge) |
| 6 Pop-up crabs | 16 pop-ups | hit them before they duck |
| 7 Crab train | 6 × 7 | single file |
| 8 Last tide | 6 × 7 | two kings in the last two surges |

After round 8 the rounds come round again with 25% more crabs and 8% more speed each lap. Kills within 1.5 s build a combo (up to ×4); each cleared round adds 100 plus 100 per heart left. Best score is kept on the device.

**How crabs find their way.** Both apps keep a 120 × 120 grid of 5 cm cells round the castle (`ARCrabGrid.swift`, `ObstacleGrid.kt`, the same rules). Depth points between 5 cm and 25 cm above the surface block a cell; points on the surface clear it; on a table, points well below the top mark the edge, and crabs only walk where the table has been seen. Things higher than 25 cm (a table top over the floor) don't block crabs, who walk underneath, but throws still hit them. Blocked cells grow by one cell so legs stay clear, and crabs find their way with A*, then cut corners they can see past, and find a new way whenever the map changes. If they're boxed in, they climb straight over.

- **iPhone (ARKit):** on iPhones with LiDAR (Pro models), the scene mesh fills the map every second and also hides crabs behind real things. Other iPhones use ARKit's tracked feature points and found walls, and hide crabs behind people.
- **Android (ARCore):** ARCore's depth image (from a time-of-flight sensor where the phone has one, otherwise from the camera moving) fills the map a few times a second and hides crabs behind real things. Phones without depth support use ARCore's tracked points and found walls. ARCore is optional in the manifest, so the Play Store still offers the app to every phone.

The iPhone code is `ios-ar/CrabAttackAR/` (SceneKit); the Android code is `android/app/src/main/java/com/saucyfinn/crabattack/ar/`, with the 3D engine in `ar/scene/` copied from Spitball AR. `.github/workflows/android-build.yml` builds the Android app and runs the map's unit tests on pull requests. AR needs a real phone: it won't run in the iOS Simulator or the Android emulator.


All styles, logic, and canvas artwork are in `index.html`. The artwork is drawn with smooth vector shapes and gradients (no image files). The game adapts to portrait phone screens and also supports mouse input. Best score is stored in the browser.

### Tests

Run `node tests/game.test.js` (Node 18+, no dependencies). It loads the game script with a stubbed browser and checks horde escalation, tough-crab armour, knockback, wet-sand speed, jumpy movement, rendering and round flow. It then plays every round with seeded casual and skilled bots, which place their prizes across the beach at the start of each round, and prints survival rates. To compare difficulty against an older build, pass it as a baseline:

```sh
git show <rev>:index.html > /tmp/old.html
node tests/game.test.js index.html /tmp/old.html
```

## Beach days: difficulty

Before a run, the start screen (and the screen after a lost round) offers three beach days:

| Mode | Difficulty | Hordes | Gap between surges | Crab speed | Jumpy crabs | Pop-ups stay up |
|---|---|---|---|---|---|---|
| 🏖️ Sunbathing | Easy | 75% | +0.6 s | 85% | half as many | 25% longer |
| 🏐 Beach sports | Hard (default) | as designed | as designed | as designed | as designed | as designed |
| 🛟 Lifeguard | Expert | 110% | −0.15 s | 105% | 25% more | 10% shorter |

Beach sports is the game exactly as designed and tuned. The choice is remembered, and each mode keeps its own best score and best round; stars are shared. With the bots, Sunbathing's two-king finales (rounds 8 and 24) are cleared almost every time, while on Lifeguard a skilled player clears them only now and then.

## Stars, retries and sound

Each round awards up to three stars: ★ for clearing it, ★ for losing no hearts, and ★ for landing a ×4 combo (four hits in a row, alternating tricks, each within two seconds). Your best stars per round are saved in the browser, and your running total shows on the start and build screens. The game never shows a last round or a maximum.

If the crabs take your castle, the game says how many crabs were left. **Retry round** replays that round from the score you started it with. **Start over** returns to round 1.

Sound effects are generated in the browser with Web Audio, so there are no audio files. Use the 🔊 button to mute; the setting is remembered. On iPhone, the ring/silent switch also silences the game. Clearing a king crab, or five or more crabs with one trick, briefly freezes the action and shakes the screen.

## Towels

Pick a towel on the start, build and retry screens; your choice is remembered. Each shows its reach, swipe width and how fast spins and power snaps recharge.

| Towel | Reach | Swipe width | Big-trick recharge | Special |
|---|---|---|---|---|
| Beach towel | 210 | 46 | 2 s | All-rounder |
| Pool towel | 270 | 38 | 2 s | Longest reach, narrow swipes |
| Bath sheet | 185 | 56 | 3 s | Widest swipes |
| Wet towel | 200 | 44 | 2 s | Snaps and sweeps clear shell crabs in one hit (kings still need a spin or power snap) |

Whips add their usual 70–200 extra reach on top of the towel's. In bot tests every towel clears the late rounds at a similar rate.

## The cowboy

He stands guard in front of the castle, seen from behind as he faces the sea, and turns toward the crab nearest the castle. His towel only reaches crabs within its reach of him (210 game units for the beach towel), shown by a dashed ring while you aim and at the start of each round. A whip reaches farther, up to 410 units with a full backswing. A trick aimed only at crabs out of reach says *Out of reach*.

## Prizes

Each round you clear ends with a prize ceremony: a battered king crab (crown askew, bandaged head, black eye) limps up the beach with your prize and hands it to the cowboy, streamers pop from both bottom corners at once, and a **You won!** card shows the prize's picture and name. **Collect prize** (or Enter) opens the build screen. Taps and swipes on the beach are ignored until the card shows, so a last flick at the end of a round can't cut the handover short.

Each round you clear wins a prize: jandals, then a sun lounger, a chilly bin, a beach umbrella, a boogie board, a windbreak and a picnic hamper. Before each round starts, a setup step shows the tray of prizes beside the castle: drag prizes onto the open sand, drag placed ones to move them, or drag one off the sand to put it back, then press **Start round**. Prizes stay where you put them from round to round (and on retries) until you move them; **Start over** clears the beach. A crab that walks into a prize stops for a moment before climbing over, and the prize is knocked over after holding up its quota of crabs, coming back fresh next round.

| Prize | Holds each crab | Crabs before it falls |
|---|---|---|
| Jandals | 0.45 s | 3 |
| Sun lounger | 0.5 s | 6 |
| Chilly bin | 0.8 s | 5 |
| Beach umbrella | 0.55 s | 7 |
| Boogie board | 0.6 s | 6 |
| Windbreak | 0.6 s | 9 |
| Picnic hamper | 1.1 s | 5 |

Kings shove through in half the time.

Each new beach starts with clear sand and an empty tray, and has its own seven prizes. Before its first round, a **New beach!** card introduces it: which beach it is (and the lap), what is new there, and the last beach's prizes packed in the car. **Hit the beach** starts the round; **Home screen** goes to the start screen, where **Continue** comes back to the card; **Start over** goes back to round 1. Each beach's prizes are won in this order:

| Beach | Prizes (hold time · crabs before it falls) |
|---|---|
| Rocky Point | Bucket and spade (0.5 s · 4), Snorkel set (0.5 s · 4), Lilo (0.55 s · 6), Beach cricket set (0.6 s · 5), Kayak (0.6 s · 7), Surfboard (0.6 s · 7), Volleyball net (0.65 s · 10) |
| Night Tide | Lantern (0.7 s · 4), Fish and chips (1.3 s · 5), Sleeping bag (0.6 s · 6), Campfire (0.9 s · 6), Telescope (0.6 s · 5), Hammock (0.6 s · 9), Tent (0.8 s · 9) |

The last round of each beach wins no prize: clearing it saves the beach and moves on to the next one.

## Golden towel

Reaching a ×3 combo (three different tricks in a row, each within two seconds) turns the towel golden for 4 seconds: 50 units more reach, 12 units wider swipes, and one step more hitting power, so sweeps clear shell crabs and whips clear kings. A ring above the cowboy's hat shows the time left. It can trigger again 10 seconds after it wears off.

## Towel tricks

- **Tap — Snap:** shoo one nearby crab.
- **Swipe — Sweep:** catch multiple crabs along your swipe.
- **Swing and release — Whip:** like a golf swing. Drag back to wind up while a power bar fills and a dashed line previews the reach, then swing forward and let go. The towel cracks in the direction of the forward swing, reaching 70–200 game units beyond your finger depending on the backswing. A full backswing is a **Perfect swing** that hits a wider strip. A plain fast flick is now an ordinary sweep.
- **Draw a circle — Spin:** clears crabs within a 125-unit radius. Works clockwise or counterclockwise.
- **Hold and release — Power snap:** hold still for 0.55 seconds, then release for a 110-unit area snap. The ring shows when it is ready.

Spin and power snap share a recharge (two seconds for most towels). Successful different tricks within two seconds build a combo, awarding up to 15 bonus points. Snaps, sweeps and swings have no cooldown. The optional **?** guide pauses gameplay. Interrupted gestures are cancelled; additional fingers are ignored during a gesture.

This repository is a touch-browser prototype designed for iPhone. `ios/` wraps it in a small SwiftUI app (see **iOS app** below); it is not yet an App Store release. Gesture logic is tested with simulated touch paths; physical iPhone testing is still needed.

## Crab hordes

Pressure builds across the game and within each round:

| Round | Surges | Crabs | Gap between surges | New threat |
|---|---|---|---|---|
| 1 Beach day | 3 | 36 | 3.5 s | — |
| 2 Incoming tide | 3 | 39 | 3.2 s | wet sand |
| 3 Both sides | 4 | 66 | 3.0 s | shell crabs |
| 4 Crab parade | 4 | 70 | 2.7 s | jumpy crabs |
| 5 Diving crabs | 5 | 100 | 2.5 s | king crabs |
| 6 Pop-up crabs | — | 34 | pops every 1 s, down to 0.45 s | crabs burrow up one at a time |
| 7 Crab train | 6 | 141 | 2.4 s | more jumpy and shell crabs |
| 8 Last tide | 6 | 147 | 2.4 s | two kings per surge |

After Sunny Bay (rounds 1–8) come two more beaches of eight rounds. Each starts a little easier than round 8 to make room for its new crabs, then builds to two kings per surge again. Rounds 1–8 play exactly as before.

**Rocky Point** (rocks and rock pools along the edges)

| Round | Surges | Crabs | Gap between surges | New threat |
|---|---|---|---|---|
| 9 Rock hop | 3 | 39 | 3.3 s | hermit crabs |
| 10 Hermit hollow | 3 | 42 | 3.2 s | more hermits |
| 11 Twin trouble | 4 | 62 | 3.1 s | twin crabs |
| 12 Rock pool run | 4 | 66 | 3.0 s | rock pools (wet) |
| 13 Shell game | 4 | 70 | 2.9 s | shells, hermits and twins |
| 14 Pop-up pools | — | 38 | pops as in round 6, a little faster | crabs burrow up one at a time |
| 15 Crab conga | 5 | 100 | 2.6 s | one king per surge |
| 16 King of the rocks | 6 | 129 | 2.5 s | two kings per surge |

**Night Tide** (dark sand under the moon)

| Round | Surges | Crabs | Gap between surges | New threat |
|---|---|---|---|---|
| 17 Moonrise | 3 | 42 | 3.2 s | ghost crabs |
| 18 Ghost walk | 3 | 45 | 3.1 s | more ghosts |
| 19 Glow tide | 4 | 66 | 2.9 s | glowing water (wet) |
| 20 Moon dance | 4 | 70 | 2.8 s | hermits and ghosts |
| 21 Midnight pop-ups | — | 42 | pops as in round 6, faster still | pop-ups in the dark |
| 22 Twin moons | 5 | 100 | 2.6 s | one king, twins and ghosts |
| 23 Ghost train | 5 | 100 | 2.5 s | kings on the ghost train |
| 24 Last light | 6 | 123 | 2.5 s | two kings per surge |

Each round also has a movement pattern (sway, sides, parade, dive, train, wiggle or pop-up), shared with the first beach's rounds of the same style.

**The endless tide.** After round 24 the three beaches come round again as round 25 onwards, named "Beach day II", "Rock hop II" and so on (then III, IV…). Each lap adds 2 crabs to every surge, trims the gaps between surges, makes crabs a little faster and jumpier, lets hermit and twin crabs turn up on every beach (ghosts stay on Night Tide), and adds a king from the middle of each beach. Prizes come back **golden**: they hold crabs 15% longer and last for 2 more crabs per lap. The climb stops after the fourth lap (round 97 on), so the tide can go on for good: each lap's first rounds stay easy, and its two-king finale stays hard but beatable. The HUD shows only the round number, and the lock screen doesn't name a last round.

From round 3, each surge is one crab bigger than the last, and every surge is slightly faster. Rounds 1–2 use only plain crabs that follow predictable paths. The build screen previews the next round's threat.

**Jumpy crabs** (from round 4, up to about half the horde by round 8) sidestep at random, dash forward and stop suddenly. A puff of sand marks a dash. On wet sand, dashes are reduced so they don't stack with the water's double speed.

**Tough crabs** need stronger tricks:

- **Purple shell crab** (round 3+, 20 points): a whip, spin or power snap clears it. A tap or sweep cracks the shell and knocks it back, and the next hit clears it.
- **Crowned king crab** (round 5+, 40 points): only a spin or power snap clears it. Other tricks knock it back and stun it briefly. Kings are bigger and a little slower.

**New crabs on the later beaches:**

- **Hermit crab** (Rocky Point on, 20 points): every second or so it ducks into its spiral shell for about a second and stops moving. Any trick that reaches it then does nothing ("a hermit hid!"); hit it when it peeks out.
- **Twin crab** (round 11 on, 15 points): a tap, sweep or whip clears it but splits it into two small, quick baby crabs (5 points each). A spin or power snap clears it whole.
- **Ghost crab** (Night Tide, every lap, 20 points): a pale crab that zigzags and fades in and out. The towel passes straight through a faded ghost; it can only be hit while it shows (a little over half the time).

**Pop-up crabs** (round 6) burrow up anywhere on the far half of the beach, well away from the castle. They duck under swipes, spins and whips, so only a tap within 34 units of the crab catches one, at any distance from the cowboy. A crab left up too long (1.7 s at first, 1.1 s by the end, a little less on later beaches and laps) runs for the castle.

Wet sand still doubles crab speed in round 2. Knockbacks never push crabs off the beach. After a hit, the castle has 0.9 seconds of protection so simultaneous arrivals cannot take all three hearts in one frame. Particle effects and towel trails are capped for the phone prototype.
