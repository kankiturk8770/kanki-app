# Kanki VPN app — state

## 1.57.11 (versionCode 149) — the trial button opens the trial
- `BOT_TRIAL_URL` = `?start=trial` (panel 4.6.7: the choice of three kinds) behind `trialInBot()` and `shareText()`; an older bot opens its main menu with the same link.

## 1.57.10 (versionCode 148) — the core's sockets stay outside the VPN, handovers from the first second, a quiet dark screen
- `ProtectSocket` (`filesDir/protect.sock`, 0600, own uid only, one per connection, closed in `shutdown()`): libxray.so sends every socket it opens (`xray-trim/protect.go`, `KANKI_PROTECT`) before it connects and dials only after the answer 1. `serverRoutes` stays as the second guard; a phone that cannot open the socket connects as before. Probes and tests run without it. `upstream.patch` keeps Xray's local DNS client on `net.DefaultResolver`: with a dialer controller it would ask 127.0.0.1:53.
- `Cores.dnsList`: IPv4 first, no zone (`%wlan0`), nothing unspecified, link-local or multicast; the core skips an entry it cannot read instead of ending with 23.
- `KankiHyService.start` takes `lastNet` from `UnderlyingNet.current` at once, so the first card has it and a change during the start is healed. `UnderlyingNet(cm, from)` says nothing until the system has named `from` or it is gone: mobile data named before Wi-Fi is no handover.
- `GeoLookup`: `lookupSelf` over `UnderlyingNet.current`, its sockets protected (`OutsideSockets` around the system's own factory, all TLS checks as they are); `lookupExit` always inside the VPN. `race`: geojs.io 400 ms after ipinfo.io, 4.5 s for both.
- Battery: `LocalShown` (`Curtain`) is false below `STARTED`; a dark screen stops the notice's numbers and, with the VPN off, slows `watchState` to 5 s; libawg.so prints `STAT` only when a number moved (the first one always).

## 1.57.9 (versionCode 147) — a quiet log, locations over HTTPS only, a clean Android Lint
- The system log of a release names nothing of the user's: an exception goes there as `forLog()` (`Logs.kt`: its kind; the message only in a debug build), the lines of the AWG core and an excluded app's package only in a debug build. `keepLog` still sees every line, so `K-101`..`K-109` are found as before. Guard: `UiHardeningTest.a_release_logs_nothing_of_the_users` scans the sources.
- `GeoLookup`: `ipinfo.io`, then `get.geojs.io` (`parseGeoJs`), both HTTPS. Cleartext is left only for the two 204 probes (`network_security_config.xml`).
- `PanelTls.signers`: a pin counts only on the server's certificate or one that signed it; a pinned certificate laid beside a foreign chain passed before.
- Lint: `gradle :app:lintDebug` is part of `strict-gate.yml` (`abortOnError`). Left on purpose, as warnings: newer versions (`GradleDependency` 4, `AndroidGradlePluginVersion`, `OldTargetApi`), `CustomX509TrustManager` (the pins above, checked in every handshake) and `DataExtractionRules` (`allowBackup="false"` stands; the attribute is a change of the manifest). Settings are written with `prefs.edit { … }`; only `SecurePrefs` commits by itself, and says when the disk refused.

## 1.57.8 (versionCode 146) — a ping closes behind itself, glass cards, the deeper Connect button
- `RealPing.proxied`: the last request of a ping says `Connection: close` (the first of two keeps the connection), so the way to the server ends with the answer (`RealPingTest`). No `policy` in `XrayProbe.config`: the trimmed core refuses it (`XrayCoreTest`), and measured with the official core `connIdle 2` closed nothing earlier (gRPC/XHTTP/hy2 pools stay until the probe core exits) and lost every server that needs over 2 s to answer.
- Glass: `softGlass` = `glassFace` (shadow only outside the shape, frosted top, dark bottom, line of light, gradient border; built once in `drawWithCache`) + `clip`. Under `GLASS_SMALL` (36 dp) a flat shadow and 60 % of the light. A deeper gradient makes the rows of the server sheet flicker while it slides in: `TransitionsTest` measures it (limit 70, now 66). `glassFace(base = …)` alone where the content must not be cut (location chip on the map).
- Orb: bezel, groove, dome cap and the soft light of the lens are drawn in every state and never move; off = zero frames still (`HomeLookTest`). `glint()` = an arc of light with soft ends. The cap ends above the lens (`SHEEN_END`), nothing leaves `RING_REACH`.
- «اشتراک من» starts with `Heading` on the line of the settings' title, parts at one distance from the top; `SubTabUi.crowded` (online > max > 0) = number in `K.Warn`. `ReadingsTest` guards both. `FixedRowFont` (letters up to 1.15×) now holds the server card too, whose height is fixed like the readings'. New shots: `f130-*` (font scale 1.3) and English ones of the other three themes.

## 1.57.7 (versionCode 145) — a smaller APK, nothing removed
- `libxray.so` = the official Xray-core at one commit with only the app's parts: `xray-trim/build.sh` (the one place of version, commit and Go; used by build.yml, strict-gate.yml and `android-x86.sh`), `main.go` (what is in: SOCKS in; VLESS, VMess, Trojan, SS, SS2022, Hysteria2, blackhole out; every transport and finalmask except noise scripts), `router.go` (inbound tag → outbound only), `upstream.patch` (only takes out). A new protocol or transport in `Xray.kt` goes into `main.go` too; `XrayCoreTest` and `XrayConfigTest` give every config to that binary (`KANKI_XRAY`, set in strict-gate.yml; without it `XrayCoreTest` is skipped).
- Built without cgo it cannot ask Android for a name: `Cores.command` passes the phone's DNS servers as `KANKI_DNS` (only for a name inside a link's settings, as an ECH server).
- Map: `tools/packmap.py` packs Natural Earth 5.1.2 into `assets/countries.bin` (KMAP2, format in its header), read whole or not at all by `MapData.read`. Windows keeps its own KMAP1 and script.
- Fonts: Vazirmatn is six files, one per weight (committed). Never one variable file: Compose 1.7 drops its weight now and then, and on a real phone the Persian texts were thin (`FontWeightTest`). Poppins cut to Latin. `fetchAssets` (`app/build.gradle.kts`) is the only place that downloads fonts and map: pinned, hashed, an error on CI and a warning at home.

## 1.57.6 (versionCode 144) — support codes, R8 over the app's own code, two servers in one XHTTP link
- Error codes: `errorCode(why)`/`ConnCode` (`K-101`..`K-109`, `ConnFlow.kt`) and `PanelError.Kind.code` (`K-201`..`K-212`), table for the support in `docs/ERROR-CODES.md` (read by `ErrorCodeTest`). A text and its code are one `Told`: set them with `AppState.fail/say(text, code)`; a plain `error = …` or `toast = …` has no code. `CodeMark` draws it (alert, login, toast).
- R8: `proguard-rules.pro` keeps only what is found by name: `TProxyService` + natives, `R$font`, the five manifest classes. `tools/check_dex.py` proves it on every APK (build.yml, live.yml). A new class found by reflection or JNI goes in both. A crash report of a user needs `mapping.txt` of that very build (not published: build the same commit again).
- Routes: `vpnRoutes(servers)` = the card's routes without any of the connection's servers (`routesExcluding(ips)`); `XrayCfg.hosts(link)` = one server, or two when XHTTP `extra.downloadSettings` names another. Both are resolved before the card, dialed by address (`dialByIp` keeps the name for SNI/Host), and followed when they move (`TunServer`, `movedServers`).
- Android 8/9 (`!AppGate.supported`): no gate, so `gameAppsSub/gameAppsHint` never say that other apps are closed.
- Live test ends with the minified release installed over the debug build: kept account, Connect, traffic through tun2socks, no name gone.

## 1.57.5 (versionCode 143) — one home for every transition, three-row readings, a camera that a late frame cannot throw
- `Transitions.kt` holds every transition of the app, each with a soft way in and a soft way out (list in its header). A screen never builds its own `AnimatedVisibility/AnimatedContent/SizeTransform`; guard `TransitionsTest` scans the sources and films every transition and the real screens: no frame may make most of a change.
- Words: `TextFade` (crossfade, `SizeTransform(clip = false)`, never a slide) replaced `Roll`; `PickText` for a name that gets bold, `Swap` for a whole part, `Renew` for another list (no ghost of the old one), `rememberRows` + `going` for rows that leave a list, `turnover` for the language. `animateContentSize` is not used: it cuts letters.
- `softly` is the clock of the big moves (camera, pins, line, `StageFade`): a frame that is late moves it on by 34 ms at most. The jump to and from NL/SE was a 15–40 ms picture of the land on the main thread; `LandSheets` draws it on `mapPainter`, off the main thread. Camera 380 ms, line out 220 ms, pins 200 ms.
- Map while off: only «شما» (`MapMarks` empty). `shownAs`: the chip leaves «IP شما» in the first frame of Disconnecting; while the server is being chosen no flag is shown.
- Readings: `StatCell` = sign + name / value / wave in a fixed 52×11 dp; `Waves` starts with flat samples, so all three waves come with Connected. Card: `HomeUi.auto` says «اتصال خودکار · بهترین مسیر» until a server is chosen.
- `Globe.kt`: `NO_FLAG` (no country: automatic choice, unknown server) is drawn by `FlagBadge` as a globe in the theme's colours over the whole disc, its land traced from the app's own map; the emoji itself is only for the text of the system notification.
- Sheets: `sideFor` (a side without servers is «all»), chips with 0 are off at .38, `bestLine` always «بهترین مسیر کل: name · protocol», `xrayKindOf` reads « - » as «·». `edgeFade` + a clipped page: nothing scrolls under the logo. `window_bg` = `bgMid` of the first theme.

## 1.57.4 (versionCode 142) — one colour scale for pings, the theme's background behind the system bars
- Version numbers: a release adds one to the last number only (1.57.2 → 1.57.3) and one to `versionCode`, whatever its size; a bigger step only when the owner asks.
- Edges: the bars were transparent already, but the page itself ran to black (1,1,1) at the bottom. `glassTheme` ends `bgTop`/`bgBottom` in the theme's hue (`EDGE_TINT`), `KankiBackground` darkens only its two sides, `K.Veil` (= `bgBottom`) is the shade behind sheets, dialogs and the guide, all of them in the activity's own window. Contrast scrims off in the theme (values-v29) and in `MainActivity`, cutout `always` from API 30 (values-v30). Guard: `EdgeToEdgeTest` (11 pages and overlays × 4 themes with 40/48 dp bars).
- One frame: button, state and readings follow the same `UiConnState`; a reading is one text with its unit (`Reading`: «--- ms», «86 ms»). Guard: `SmoothUiTest.the_button_the_state_and_the_numbers_change_in_one_frame` (both modes).
- Ping colours: `signalLevel` + `semanticPingColor` in `Names.kt` (<100 `K.Good`, <200 `K.Fair`, else `K.Bad`, unknown `K.Sub`) for number, bars and pulse chart everywhere; never the theme's colour, never the selection. `K.Warn`/`K.Red` are for warnings and errors.
- Notice: `AppState.toast` stands for `TOAST_MS` (2 s) in the frame of the readings on Home (`HomeUi.notice`), elsewhere and over a sheet it is `GlassToast` above the bottom bar.
- Server card: its text comes from `cardName`/`cardIso` and never from a map pin (a server of unknown country has none; the whole card vanished with it). `isSilent` reads the ping before its time, or the card misses the first silent answer.
- `GlassSheet`: its surface runs to the display's edge, the insets are padding inside it; there is no second window. `MapCamera.TOP_AIR` keeps the name of a server north of the user clear of the header, only where the route itself does not lose its place for it (a very short map). `WorldMapTest` tries every pair of countries.
- Pages: inside `key { }` an `if (…) Modifier else Modifier.x { }` made Compose build the whole content again, so a page of `StageFade` was rebuilt as it began to leave (login lost its code). Use `Modifier.readable(on)` / `touchable(on)`, never an `if` there. Guards: `no_frame_between_two_screens_is_empty`, `the_code_stays_in_its_field_while_the_login_page_leaves`.
- «My subscription»: `readUsage()` reads the subscription page alone when the tab is seen (once a minute, and again after a connect or disconnect) and changes only the numbers; `refreshNow()` returns the result for the notice. `usageKnown()` = the last read is of this connection state and under 10 minutes old; until then the card shows a shimmer, not an old count. Guards in `RenewFlowTest`, `PolishTest`.
- Colours: hex values live only in `Ui.kt` (the four themes, the three ping colours, warning and error). Guard: `LocaleThemeTest.no_colour_is_fixed_outside_the_themes`.

## 1.57.3 (versionCode 141) — one camera for the whole world, radar for near servers, quiet login, no empty frame, every surface in its theme
- Map camera: `MapCamera.kt` (pure, no country named). `mapScene(frame, pins, user, route)` picks `MapFocus` USER (off: regional zoom `HOME_SPAN` on the user), ROUTE (both ends with the room of their flag, name, wave and «شما» label, below an alert, off the chip `corner`) or LOCAL (nearer than `NEAR_DEG`, `NEAR_HOME_DEG` in one country, or an arc under `ARC_MIN`: camera on the server, «شما» fades, radar, no line). `fitView` solves the closest view for those rooms and goes the short way round the earth. `MapStage` moves camera (`CAMERA_MS`) and marks (`PIN_MS` 200) on two clocks, always from what is on the screen.
- Map drawing: `MapLand.kt` = land sheet 2560×1280 Alpha8 and lit-country sprites tinted by the theme; `WorldMapUi.kt` = route, `radar()`, pins, `glassTag` (one look for names and «شما»). `RouteMotion.local` = radar instead of an arc; `hide`. `frameView`/`safePoints` are gone. Guard: `WorldMapTest` (every pair of countries on several map sizes).
- Home: `LocationChip` in the top corner of the map (start side), `TextFade` (1.57.5) for its words. Orb: `padShare` = the gamepad from the first live frame.
- Screens: `StageFade` pre-composes the target and cross-fades (`STAGE_MS` 280, the shares always add up to one). `LoginUi`: header, one card, text links; `CodeField` monospace, shrinks in steps until the whole code is seen, card mark only when empty.
- Theme: `K.Frost`, tinted `K.Sub`, `softGlass` gradients; route tags and off states come from the palette, ping colour only from the number. XHTTP kinds read `XHTTP · Reality`; in a narrow row the kind gives way, the status never. `T(fit = true)` = `shrinkToFit`: one layout pass, down to `LEAST_FIT` of the text's size at the normal phone font. Guard: `SmoothUiTest`.
- Texts: the user has a code and servers, nothing else. No text names the panel, the core, a relay, a certificate or a status code; `PanelError.persian` says what to do and its `kind` goes to the log; `errorDetail` is never drawn (the «details» toggle is gone); `mtuError` gives the allowed range. Guard: `LocaleThemeTest.no_text_speaks_of_what_lies_behind_the_app`.

## 1.57.2 (versionCode 140) — one display state with its own least times, map route and pins rebuilt, calm home, true edge to edge
- State: `ConnMotion.kt` = `UiConnState` (Disconnected, Connecting ≥ 300 ms, Connected, Disconnecting ≥ 280 ms), made from `vstate` by `nextConn` in `HomeContent` (`rememberUiConn`) and given to the orb, modes, chip, map, card and stats; `HomeUi.shownAs` keeps the live server, exit country and pin while «disconnecting». Display only: `AppState.vstate` and the engine wait for nothing. `lights()` = 450 ms up, 340 ms down. `LinkView` is gone. `LiveUi.rx/tx` are null until the first real sample.
- Orb: `OrbSpin` adds up angles (speed changes never jump), stops when off; the off state has a static neon rim. The words change by `TextFade` (1.57.5).
- Map: `RouteMotion.gen` + `seconds()` = lights only from a whole line of this generation, from 0; the exit's exact place (`follow`) moves the line, never redraws it. `arcControl` bends short steep routes to the left, `youLabel` puts «شما» opposite the line, `MapStage.gone/pinSeen` cross-fade pins of two countries. The camera was rebuilt in 1.57.3.
- Home: no quota chip; card line = city · `XrayCfg.routeLabel`; `AppState.searching` = automatic mode still choosing. `shownPick()` skips a last-good server just found silent (`isSilent`, as the automatic connection does).
- Screen: `Curtain` = the splash over the already composed stage (`LocalShown` false under it, `LocalSettled` after it). `safeEdges()` = bars ∪ cutout, applied by `MainFrame`, `GlassSheet`, `AppPicker`, toast, guide and dialogs, never by `MainActivity`; themes in `values`, `-v28`, `-v29`, `-v31`. Tabs only fade (`TAB_MS` 180).
- Sheets: `bestServer`/`bestLine`, `ServerLink` (row status only when special), `GlassSheet(back)`. Guards: `ConnMotionTest`, `HomeLookTest`, `PolishTest`, `UiHardeningTest`.

## 1.57.1 (versionCode 139) — recovery on a network change, one set of user choices, live test that can fail, alive orb and modes
- Network change: `heal(networkChanged = true)` asks `newAddress()` first (moved: straight into `renew(my, moved)`, no probe, no second lookup), else one short check (`HANDOVER_ALIVE_MS` 1.5 s, 2 tries) before `renew`; after it the usual `ALIVE_MS`. `Lookup.tunnel` (`server`, `newAddress`) has 6 reserved threads that pings never take. `TUN_MTU` 1400 (tun2socks card; an `MTU =` line wins, `tunMtu`).
- `TunnelChoices.on(server text)` = the one place that puts MTU, keepalive, IPv6 strip, excluded apps, games gate and DNS on a config, for `connect` and `connectLast`. `LastConfig` keeps the server's own text + `lastproto` (older saves: derived, their old choices are taken off). `GameApps.allowed` drops `NEVER` before the empty check → `GAME_NONE`.
- Gate: `packetPair` (gate end non-blocking) + `CorePipe` (one writer at a time, a full pipe drops that packet only). `WgConf.Tag` = the parsed I1–I5, canonical for UAPI and `WgHello`. Hysteria2 with `insecure` and neither `pinSHA256` nor `vcn` is refused (`CERT_FAILED`).
- Names: `XrayCfg.kindLabel(link, via)` = the kind on every card («VLESS XHTTP · CDN»); `xrayKindOf` never reads panel 4.5+ numbered names. UI: `tails` (tapered lights from nested GPU circles), `liveRing` inside `GLOW`, clocks only while something is lit. Guards: `ChoicesFlowTest`, `HomeLookTest`, `NetworkHardeningTest`, `GateRulesTest`.
- Live test (`.github/live/android.sh`, `live.yml` on `claude/**` or by hand): the «game» is `com.android.shell`, Chrome must be closed in gaming; any LEAK, failed connection or empty subscription = exit 1. The repo is public: only verdicts are printed.

## 1.57.0 (versionCode 138) — new logo, two-phase route animation, one theme palette, clean screen changes, tidy config names, one DNS path
- Logo: adaptive icon in `mipmap-*` (background, foreground, monochrome) + `values-v31` splash on `window_bg`; in the app `LogoUi.KankiLogo` = neutral metal + a white glass mask tinted with the theme. `ic_launcher-playstore.png` = the 512 px store icon. `LoginUi.kt` = the login screen's look (no key icon: Play Protect).
- Map: `WorldMap.kt` = data, frames, arc and packet maths; `WorldMapUi.kt` = three layers (cached Alpha8 land, live route, pins). `MapStage` glides between scenes; `RouteMotion` traces the arc (450 ms), then a fresh clock starts the packets.
- Theme: `KankiThemePalette` is the only source of colour; «connected / active / selected» = `K.Gold` (primary) in every theme, `K.Good/Warn/Red` only for measured quality, `RouteDirect/RouteTunnel` for the two routes. `modeColor/protoColor/familyColor` are gone.
- Live numbers go through `LiveUi` (lambdas read only by their own cell). `AppState.shownSec()` = time since the screen said «connected». Every state change of the home screen takes `STATE_MS`; tabs change one after the other (`TAB_MS`).
- Transitions: `Transitions.kt` is the one place for them (see 1.57.5). `MainActivity` stages = SPLASH/LOGIN/UNLOCK/HOME/LEAVING on one opaque background, the old one fully out before the new one; `TourMotion` = one clock for the tour's light, card and caret; the map does not move while its page is still appearing (`LocalSettled`).
- Names: `placeName` = country only, `numberConfigs` = 1, 2, 3 per country and protocol family (direct, CDN, tunnel; panel order), `configName` for lists, notifications and messages. The panel's own numbers are cut off for unknown countries.
- DNS: `DnsOptions.apply` replaces every DNS line, refuses local addresses; `LastConfig` keeps the server's own DNS and `connectLast` (tile, Always-On) applies the current choice; `KankiHyService.card` never goes up without a DNS server. Guard: `DnsFlowTest`.
- Connection audit (same version): hev runs with `pipeline: true` (without it each new connection waited ~410 ms in the kernel for the SOCKS handshake). `RealPing.first` = the one way to ask «does it answer»: a request is never cut, a further one joins beside it; `alive()` (8 s) is the health check, `awaitHandshake` and `XrayProbe.measure` use the same. `XrayProbe.Run.all` measures the names resolved within 800 ms at once, late ones in a next round. `connectFilterAuto` ends with a patient scan (8 s) and slow answers before «no server answered».
- `Cores.awaitGone` iterates the live set (a core leaving that moment failed the next start). `tries` (revive, Always-On) waits for the phone's own network before each try.
- Gaming gate: `GateRules.kt` = verdict per packet, `OwnerCache`, `Fragments`, refusals; the owner question to Android runs on `kanki-gate-ask`, never on the packet thread (`OwnerCache.serve`: an expired owner serves ≤ 5 s while asked again). `AppGate` = only card, socket pair and threads. Guard: `GateRulesTest`.
- Panel note: AmneziaWG `RandomTrailers = on` together with wide H1–H4 ranges loses 3–8 % of packets (upstream amneziawg-go reads data as handshakes); single H values lose none.

## 1.56.0 (versionCode 137) — real delay for Xray/Hysteria2, Latin digits, interface pass over the four themes
- Ping: `XrayProbe` (VPN off only) = one `libxray.so` for a batch, one loopback SOCKS port per config (`SocksAuth`, JSON by stdin), `RealPing.proxied(single = false)` through each; a refused batch is bisected, `cancelAll()` in `runExclusive`/`userDisconnect`. `QuicPing`, `Probe.tcp/hysteria`, `RealPing.l3` gone: no fake ping is left. `AppStateSmart.realScan` = the same probe before an automatic connect; WG/AWG pre-scoring stays keyless ICMP.
- `probe/pingAll/measureFamily(force)`; while up other Xray/hy2 rows keep their last real ping. `keepSeries` = gaming series → `pings` and `gameQ`. `shownPick()` = manual pick → `lastGood(mode)` → best ping of the mode. `locateExit()` works without a node (`connectLast`).
- Digits: `latinDigits` in `T`/`NumT`, `trf` = `Locale.US`, `fa-IR-u-nu-latn`; typed Persian digits still accepted (`PanelLink`, `mtuDigits`). Guard: `DigitsTest`.
- Home: nothing of the orb is drawn past `RING_REACH`; `homeSizes` keeps `RING_GAP` (18 dp) to the modes. Theme base near #0A0A0A, light edges `K.Rim` (theme-tinted), `KankiSwitch` is the one switch, `AppPicker` = the opaque app list. Guard: `HomeLookTest`.

## 1.55.2 (versionCode 136) — full re-read of 1.55: measurements that end with an attempt, no stale state
- `Probe.wg/wgSeries(stop)` + `AppState.newAttempt()`: a connect or disconnect ends a running measurement (no second handshake with the user's key) and its half result is never stored (`probe` counts it as skipped, `measureFamily` runs again).
- `KankiHyService.alive` = false at once for a dead core. `dropLive()` (ping, graph, exit country) on every way a tunnel goes; `connectLast` clears `activeKey`; logout closes every sheet.
- `MTU_RANGE` 1280..1500 is the one range of the sheet, `applyMtu` and the engine.

## 1.55.1 (versionCode 135) — interface pass over 1.55.0, probes through the core's proxy
- State: `RealPing.live()` picks proxy or L3 by `HyEngine.socks`, tries both 204 pages; `quick()/alive()` go through the proxy (one request, no `Lookup` thread) when it exists. `Lookup.server` = bounded address of the server (3 × 5 s, cancellable), `THREADS` 24.
- Tabs: `MainFrame` keeps all three composed (`TabPage`, `LocalShown` stops hidden animations and telemetry); one `TabMotion` drives the content and `BottomBar`. All pages end above the Home button (`NAV_RISE`), `edgeFade` on the scrolling ones.
- Sheets: `SheetKit.kt` (`GlassSheet`: fixed height, drag to dismiss, `imePadding`; `Lingering`) under both mode sheets and the home card's picker; `SheetSettings.kt` (`MtuFields`, `mtuError`, explicit save).
- Theme: `Palette.fill/fillEnd/onFill` (≥ 4.5:1, test-guarded) for every filled button; `softGlass` for selected cards and tags. `openTelegram` = `tg://resolve` first, then the t.me page. Tests: `PolishTest` (real composables, 360×640).

## 1.55.0 (versionCode 134) — reliability pass, 3-tab wave bar, sheets instead of the Servers tab
- Engine: `heal()` re-resolves the server on the new network (`Lookup`, bounded DNS): same IP → `swapCore`, new IP → tun rebuilt (`movedAddress`). `RealPing` through SOCKS sends the name (no local DNS). `Cores` tracks processes and refuses to start over a live one; `HevConfig` = one `hev-*.yaml` per run. The service is exported (guarded by BIND_VPN_SERVICE) and `leave()` drops the foreground notice.
- Xray: fragment and mKCP masks merge into `finalmask` (last entry = outermost, `udphop` last); hy2 `hop-interval`, `vcn`; certificate faults → `CERT_FAILED`. DNS is IPv4 only (`DnsOptions.saved` cleans old values).
- Connect: only the orb connects. `AppStateSmart` = `preScore` (signs in nowhere) → one-by-one real tries (`AutoStages.plan`, full `VpnEngine.down` between) with last-known-good per network and mode. `tapMode` select/open sheet, `pickChanged` moves only a live tunnel, `tunnelFits` guards `VState.ON`.
- UI: `NavBar.kt` (header, `KTab`, `BottomBar`), `SheetsUi.kt` (both sheets, wrap content, MTU), `SubTab` cards (the code is never drawn), four themes. `ServersUi.kt` gone. Tests: `NetworkHardeningTest`, `LocaleThemeTest` (every Persian text has English).

## 1.54.1 (versionCode 133) — full source review: engine recovery, picks, panel links; dead code out
- Configs: `WgConf` (parser + UAPI for awg-core, replaces the amnezia AAR), `Xray.kt` one outbound builder for every link of panel 4.4.0 (gecko, mKCP, ech, xhttp, gRPC), `via` = tunnel/direct/cdn (`xraySide`).
- Engine: a core that dies restarts behind the same tun (`RestartBudget` 3/min); Always-On = `AppState.alwaysOnStart` (`UnderlyingNet`, `tries` + `Backoff`); `connectError` maps core messages; all durations monotonic.
- Picks: `shownPick` (home card), `movedXray`/`adopt` (a changed inbound keeps the manual pick by `group`+`via`), `resetPicks` on logout. Tests: `PickFlowTest`, `WgConfTest`, `EngineTest`.
- Removed: `BlockOthers`/`IncludedApplications` branch, unused palette/dims/composables, `PHRASES` partial translation (one dictionary `EN`, exact keys only).

## 1.54.0 (versionCode 132) — panel 4.4.0, two modes, one VPN service, Hysteria2 on Xray
- Panel: no `/api/app/*`. `AppApi`, `DeviceId`, offer/catalog/`app_msg` gone; trial/buy/renew only open `BOT_URL` (`renewInBot` saves `PendingRenew` first).
- Modes: `KMode` FILTER (tap = automatic, `AutoStages`; hold = sheet) and GAME; Kanki DNS removed. Home: `ConnectRow` (filter left, game right in RTL and LTR), `homeSizes`.
- Engine: only `KankiHyService` (WG/AWG `libawg.so`, Xray + Hysteria2 `libxray.so` 26.12.22 + hev); settings by stdin, never on disk. `UnderlyingNet` +
  `heal()` restart the core on the same tun; `Cores` stops them (SIGTERM, 600 ms, kill).
- Xray 26.12 refuses `vnext/servers`, `allowInsecure`, kcp `header/seed` (→ `finalmask` `mkcp-legacy`), ss `uot`: shapes in `XrayConfigTest`; check with a real core on each bump.
- `AppState` split into `AppStateConnect/Account/Ping/Places` (extensions), `HomeUi` → `OrbButton`/`StatsUi`, `Ui` → `Icons`. OPEN: Windows still on `/api/app`-era store, hysteria.exe, old Go deps.

## 1.53.0 (versionCode 131) — Store moves to the bot, gaming fragments (with panel 3.89)
- Store gone from the app: `StoreUi.kt`, `PayWatch.kt`, zxing, TON/toman/quote/status in `AppApi`, `PendingTon/PendingToman`, the `ton://` query.
  `AppApi.renew(hosts, code, deviceId)` = `POST /api/app/renew` → one-time `t.me/<bot>?start=rn_<22>` (`RENEW_LINK` only); `buyLink` = `?start=buy`.
  `AppState.renewInBot/buyInBot`; `PendingRenew` (prefs `renew_pending`, 24 h) + `watchRenewal` (foreground, 30 s, 15 min) shows the done card.
  `ServerPickerSheet/KSheet` now in `PickerUi.kt`. Old panel (404) → opens the bot root.
- Gaming: `AppGate` passes later IPv4 fragments of a passed datagram (`Fragments`: src/dst/proto/id, 5 s, cap 1024; fail-closed otherwise).
  Tests: `RenewFlowTest`, `PurchaseTest` (PendingRenew), `ConcurrencyHardeningTest` (fragments).

## 1.52.0 (versionCode 130) — Phase 2: UI hardening, build/CI secrets, tests aligned
- UI: `pressable` uses `rememberUpdatedState`; `isWebUrl`/`openUrl` (http/https only, returns Boolean); `AppState.openTonWallet` (ton://transfer/ only,
  `AppApi.openableWalletUri`); `DnsOptions.isIp/normalize` (≤4 IPs, no control chars) used by `DnsPicker` (inline error), `AppState.dns` load and `apply`;
  `SubTabUi.statusText`; `resolveFamily` (ServersUi); `GeoLookup.get` (no redirects, 200 only, 32 KiB) + `parseIpinfo/parseIpApi/geoOf`; `flagEmoji` A–Z only;
  `Sfx` under one lock; BackHandlers (login store, guide, purchase done); `LightsData` + `city_lights.csv` removed; EN map deduplicated, `trf` falls back.
- Build/CI: `KANKI_PANEL_PINS` typo fails the build; `fetchAssets` 200-only + disconnect; strict-gate pinned, keeps the Robolectric jars in the Actions cache and runs `gradle :app:testDebugUnitTest`;
  keystore 0600 and passwords via `:env`, Telegram token via `curl -K`; shots no longer overwrite Vazirmatn. Tests: `UiHardeningTest`; Shots duplicates removed.

## 1.51.0 (versionCode 129) — Phase 1 remediation: KANKI MIX removed, TON status per device, races/parsers hardened (with panel 3.85)
- KANKI MIX gone everywhere: `kmix-core/`, `Kmix.kt`, `KmixHello.kt`, libkmix in Gradle/CI/live scripts, Windows service (`cores`, `tunnel`,
  go.mod replace) and UI; saved `kankimix` → `retiredProto` → amneziawg; `SubscriptionApi.RETIRED_PROTOS` drops old panels' links.
- TON: `AppApi.status(hosts, id, deviceId)` = `POST /api/app/orders/:id/status {device_id}`; `PendingTon` (prefs `ton_pending`, 2 h) resumed on
  open/resume; `PayWatch.onTimeout`; logout `userDisconnect().join()` + clears store state, pending purchases and `coreFiles`.
- Engine: `HyEngine.shutdownIf/coreExited` (no cleanup race), foreground start (specialUse), `startDns` under lock, `Forwarder.reregister` serialized
  (5 s cooldown) + `answerOf` single deadline, `AppGate.OwnerCache` TTL, `SmartStages.scan` detached probes, `raceWith(deadlineMs)` one 45 s deadline.
  awg-core: EOF closes events, SIGTERM, ticker, umask 077 socket + SO_PEERCRED uid check. Tests: `ParserHardeningTest`, `ConcurrencyHardeningTest`, `TonPendingTest`.

## Windows 1.4.0 — Subscription tab + secure store, no trial (with Android 1.50 / panel 3.84.1)
- UI: `SubPage` (crown emblem, `SubRing` thin rings, connections, `code` row), `LineIcons` (nav_home/globe/crown/sliders, 1.75
  stroke), `NavTab` lens (no solid block), `GlassPill`; speed test and the account sheet removed; sign out in Settings.
- Store: `Store.cs` (2 steps, TON waiting view, `CheckPurchase` every 5 s while active + on `Activated`, `DoneSheet`); opens only
  `BotLink`/`TonLink`-shaped links. Service: `internal/store` (parsers, `Diff`, `Decide`, `Pending`), `sub.AppCall` (one host at a
  time), `core/purchase.go` (`StoreCatalog/Quote/Ton/Toman/Check/Cancel`, `storeMu` TryLock), IPC `store_*` + `code`.
- Not ported on purpose: free trial, first-purchase offer (trial-bound).
- OPEN (Windows, later): 1) Kanki DNS mode (Android 1.45–1.46); 2) green Kanki Glass themes (Windows still yellow/crimson). Build here: /opt/dotnet 8 (`dotnet build -c Release`), Go via GOTOOLCHAIN=auto.

## 1.50.0 (versionCode 128) — toman purchase confirmed in-app, no return link (with panel 3.84.0)
- `Purchase.kt`: `SubSnapshot` (remaining GB / expiry / active), `PurchaseDiff.changed` (ACTIVATED / RENEWED / null),
  `PurchaseAction.of` (signed in: Refresh or OtherAccount, never Login over it; signed out: Login only a valid code),
  `PendingToman` (token + snapshot in prefs `toman_pending`, 24 h). `AppApi.tomanIntent` → `TomanIntent(link, token)`,
  `AppApi.tomanStatus(hosts, token, deviceId)` (`POST /api/app/toman-intent/status`, panel 3.84.1: only the device that made
  the purchase gets an answer; 404/bad token = expired; forged code ≠ paid).
- AppState: `payToman` saves the pending purchase and `watchToman` (PayWatch, 5 s, finals paid/rejected/expired, foreground
  only; `onAppResume` wakes or restarts it from prefs, `onAppPause` stops reads). Paid → `refresh()` (no cache) + diff, one retry
  after 3 s, `PurchaseDoneCard`; rejected → toast; logout clears it. `ReturnLink`, `ingestReturn` and the `kankivpn://activated`
  intent-filter removed. Header chain button, `AccountSheet`/`AccountActions`/`accountOpen` removed: the subscription lives only in
  the SUB tab (home `StatsCard` → `HomeActions.openSub`). Tests `PurchaseTest`, `StoreFlowTest` (status reads), shot `kanki-05b-purchase-done`.

## 1.49.0 (versionCode 127) — Subscription tab, Speed Test / My Internet removed, new nav icons, one-line pay buttons (with panel 3.83.0)
- Removed `SpeedUi.kt`, `Speed.kt` (`SpeedEngine`, `Aim`, `UdpSeries`), `NetCheck.kt`, `SpeedTest.kt`, the AppState speed/net section and their I18n keys;
  the UDP packet series the gaming probe needs now lives privately in `Probe.series`. `KTab` = HOME, SERVERS, SUB, SETTINGS.
- `SubTab.kt`: `subTabUi(Account, now)` (pure; GB ring = left/limit, time ring = left/(expires − `Account.createdAt`, from panel
  `created_ts`, else 30 d); < 1 day → hours) + `SubscriptionContent` (status pill, two rings, `اتصال همزمان`, `تمدید اشتراک`, بروزرسانی ·
  کپی کد · پشتیبانی). `copyCode` copies the activation code (also in the account sheet; `subLink` removed). Test `SubTabTest`.
- 1.49.0 polish: `navIcon(kind, c)` outline-only set at exactly 1.75 dp (home, globe, VIP crown, sliders), idle `NavIdle` #8E9893,
  active = soft radial glow + light lens. `SubscriptionContent(ui, code, …)`: crown emblem header, 6.5 dp rings on a #18FFFFFF track
  (ring/gaps grow with screen height, content centred), divider + `اتصال همزمان` / `کد فعال‌سازی` (`shortCode`, tap to copy),
  48 dp CTA, three 42 dp glass pills; foot values BiDi-isolated (`ltr`). Store step 2: `PayOption(title)` single line + footnote.

## 1.48.0 (versionCode 126) — the trial's first-purchase offer: robot card + discounted store (with panel 3.82.3)
- `AppApi.offer(hosts, deviceId)` / `parseOffer` (`POST /api/app/offer`); `AppState.offer`, `loadOffer()` (home, login, store; ≤ every
  10 min). Quote / TON order / toman intent send `device_id`; the panel prices (never a percent from the app).
- Robot: `offerAlert` (Guide.kt) inside `robotAlertFor(…, offer)` after errors and the admin's notice: when the trial is ending (≥ ½
  volume, < 24 h, or over) «🎁 ۱۵٪ تخفیف روی همه‌ی پلن‌ها! فقط تا N ساعت دیگه ⏳» + «خرید با تخفیف» → `openStore(renew = true)`.
- Store step 1: `OfferRibbon` + `PlanRow(offerToman)` (struck full price over the panel's offer price); step 2 shows «تخفیف ۱۵٪ اعمال شد».
- Tests: `StoreFlowTest.the_offer_and_the_robots_card`; shots `store-640-1-offer`, `store-640-2-offer`, `store-*-0-robot-offer`.

## 1.47.0 (versionCode 125) — clean trial button, centered 2-step store with a live price card (with panel 3.82.1)
- Login: green button «تست رایگان» (shown unless the panel's catalog says trial off); device lock unchanged (`claimTrial`).
- `KDialog` (StoreUi): centered in `WindowInsets.safeDrawing` + 16/24 dp, dark backdrop over the K logo, fixed header (بازگشت ·
  title · ✕), scrolling middle, fixed footer. `KSheet` stays for the server picker. Store: step 1 plans + discount + «ادامه و
  انتخاب روش پرداخت» (`AppState.storeNext`); step 2 `QuoteCard` from `AppApi.quote` (`POST /api/app/quote`, read-only) and two
  `PayOption` cards (Tonkeeper → `payTon`, toman bot → `payToman`); a pending TON order shows `TonWaiting` on step 2;
  phone back = `storeBack()`. Store numbers ASCII (`planLine`, `asciiToman` with RLM). Tests: `StoreFlowTest.the_quote_is_read_as_the_panel_sent_it`,
  `StoreShotsSmall/Tall` (360×640 / 360×800: centred, inside the screen, footer visible; PNGs in app/build/shots).

## 1.46.2 (versionCode 124) — the VIP trial's size on the login button (with panel 3.82)
- The app's free trial is the only VIP trial (the bot's trial is V2Ray + AmneziaWG/WireGuard). `AppApi.Catalog.trialMb/trialHours`
  from `/api/app/catalog` `trial.quota_mb` (1..10240) / `trial.hours` (1..720), else 0; `AppApi.trialSize` → «2 گیگ · 2 روزه»
  (ASCII digits, `trf`, English «2 GB · 2 days»). `LoginScreen` loads the catalog once, button «تست رایگان VIP · 2 گیگ · 2 روزه»
  (plain «دریافت تست رایگان» from an older panel), hidden when `trial.on` is false. Test: `StoreFlowTest.the_trial_size_on_the_button_is_the_panels_own`.

## 1.46.1 (versionCode 123) — Tonkeeper rate summary, instant return check, clean protocol labels, expiry, 7-step tour (`main`, with panel 3.77.6)
- Store (`AppApi.orderRates`, `StoreUi.TonSummary`): `amount_toman`/`usd_amount`/`usd_toman_rate`/`ton_usd_rate` from `POST /api/app/orders`
  shown as sent (non-positive / string / absurd values dropped; missing rate → line hidden). Card above «باز کردن Tonkeeper»:
  `<ton> TON (~ $x.xx)` + `دلار … ت · تون‌کوین $…` (LRI/PDI-isolated), then «بررسی وضعیت پرداخت», then a QR / Copy fold.
  Numbers always ASCII (`Locale.US`, also in Persian): `usdText` %.2f (1.5 → 1.50), `tomanRateText` %,d (98,765),
  `tonUsdText` ≤ 3 decimals trimmed (2.0 → 2, 3.457, 1.5 → 1.50).
- `PayWatch`: one loop reads `/status` every 3 s for 30 min, at once on `MainActivity.onResume` (`AppState.onAppResume`) and on
  the button (2 s debounce, CAS); reads never overlap; only `paid`/`expired` end it. Toman bot flow and Settings bot row untouched.
- `protoLabel` (Amnezia, WireGuard, Xray, Hysteria2, KANKI MIX; no Direct/Tunnel/مستقیم/تانل) next to the route badge on the
  home server card and picker rows. Expiry `1405/10/09 · 18:31` / `30 Nov 2026 · 14:05`. Guide: 7 steps (intro, connect,
  modes, `server_card`, `dns_bar`, `store`, robot). Tests: `PayWatchTest`, `StoreFlowTest` (panel's exact JSON), `UpgradeTest`.
- Built here: Android SDK 36 at /opt/android-sdk, `gradle` 8.14.3 (no wrapper jar in repo), Maven Central via Google's mirror
  init script (repo.maven.apache.org answered 429).

## 1.46.0 — global map, free trial, Tonkeeper store, toman handover, staged Smart, LTR lock (branch `claude/amade-bash-x46is7`, with panel 3.77)
- Map (`WorldMap.kt`, `MapView.kt`): all 242 Natural Earth countries; `geoOfIso` = data-centre city table, else the country's
  `LABEL_Y/LABEL_X` (every country, Iran included); `countryName` falls back to the platform's country names. Server pins come
  from `isoOfNode` (IR no longer dropped). `frameView(points, aspect, minSpan)` frames only the real points with safe margins
  (top 28 %, sides/bottom 18 %); idle = you + all servers (min 30°), connected = you + server (min 16°). Flag-on-pole pins
  (ground dot, 15/11 dp pole, 21/15 dp badge), label only on the active pin, inactive pins that cannot fit whole or would crowd
  are a ground dot only. «You» is a radar dot, moved 22 dp aside when in the server's country. Arc from you to the pole's foot
  plus a dark ground shadow. User origin: `GeoLookup.lookupSelf` on the non-VPN network only (unchanged), cached.
- Store/trial (`AppApi.kt`, `DeviceId.kt`, `StoreUi.kt`): `/api/app/catalog|trial|orders|orders/{id}/status|toman-intent` over
  `PanelTls`; device id = SHA-256(ANDROID_ID ‖ Widevine unique id); trial 409 → «already used on this device»; TON order opens
  `ton://transfer/…`, else QR (zxing core) + copy rows; status polled every 3 s for 30 min, only `paid` activates (login or
  refresh); toman opens `https://t.me/<bot>?start=pay_<22 chars>` (validated). `kankivpn://activated?code=` intent filter
  (`singleTop`) → `ReturnLink.pending` → `ingestReturn`. Entry points: login screen, header store icon, «تمدید سرویس», robot
  renew alert.
- Home: DNS orb never dimmed (emerald when active), `DnsNotice` pill in the gap under the power button (3 s, overlay);
  «Selected server» card shows `Country · Protocol`, opens `ServerPickerSheet` filtered to the active protocol family.
- Smart (`ConnFlow.kt`): `SmartStages` xray → amnezia → hysteria2 → wireguard, each stage `race`d (1 s, losers cancelled);
  `holdConnecting` keeps the button steady. Gaming unchanged; its subtitle shortened and auto-fit (`T(fit = true)`).
- Connection state machine: `VState.DISCONNECTING`; `TapGate` (250 ms, CAS); `userDisconnect` cancels and joins the
  attempt and disconnects under `connectLock` in `NonCancellable`; cancelled attempts release the engine in `finally`; the
  background scope has a `CoroutineExceptionHandler` that frees a half-up tunnel instead of crashing.
- English: `LocalLayoutDirection` + `window.decorView.layoutDirection` + Activity configuration locale follow `LangState`;
  expiry/remaining via `PanelTime.dateShown/remainingShown` (Gregorian in English); «Kanki protocols»; speed toggle 172 dp.
- Tests: `UpgradeTest` (framing for Iran→Sweden/Turkey, Turkey→Iran, Germany→US, same country, Sydney→Singapore; tap gate
  incl. 8 threads; stage order without KANKI MIX; race cancels losers; device id; catalog/bot-link validation; return link;
  English dates), `StoreFlowTest` (catalog, trial 200/409, TON order, pending→paid, renewal, bad discount, toman link,
  past a host that answers 404 like the subscription domain's Caddy). Built here with a local Android SDK.
- Fixes after the first device test (same 1.46.0): the store's calls skip a host without the app API (404/405/5xx or no
  JSON) and reach the next (panel 3.77.1 also forwards `/api/app/*` on the subscription domain and the Iran relay); the
  selected-server card and the picker always show the route (`routeLabel`: تانل / مستقیم) and the Xray kind (VLESS…);
  the picker opens on the card's protocol; «You» stays in your own country when the server is in it too (its interior
  point, never a fixed sideways offset into a neighbour); `singleTop` instead of `singleTask` (mobsfscan task hijacking).
- Route on the card and in the picker: the same coloured `SideTag` as the Anti-filter list («مستقیم» / «تانل»).
- Smart, faster: `SmartStages.scan` probes a stage at once and returns the moment one answers at ≤ 300 ms
  (`GOOD_PING`), the rest cancelled; that one is connected with a 6 s handshake (no extra download test); only
  when a stage has no good answer (or its two best fail) the next stage; with no good ping anywhere, the fastest seen.
- Mode buttons around the dial: each label exactly under its button's centre (the 6 dp outward shift is gone) and the
  buttons 8 dp further out (`ORBIT_PUSH` 22 dp), so labels line up and never touch the dial.

## 1.45.2 — Kanki DNS registers over HTTPS (branch `ccr-94a1e97e-wsl617`, with panel 3.72)
- `KankiDns.register(DnsServer)`: `register` (https://<dns host>/r/<token>) first, `register_http` (http://<ip>/kdns/r/<token>)
  only when there is no HTTPS address or it did not answer. The engine's text is `Server = <ip> <https|-> <http|->`;
  `reregister` tries them in that order. `PlainHttp` speaks HTTPS too: TLS on the protected raw socket (SNI = host,
  system trust, `HttpsURLConnection`'s hostname check), so registration still goes around the VPN.
- Panel 3.72 can close plain HTTP (`allow_plain_http_kdns`): it then sends no `register_http` and the DNS servers answer
  410; 1.45.2 keeps working, 1.45.1 and older cannot register until they update.
- Test: `DnsRegisterTest` (engine text, plain HTTP fallback against a local server, only http/https). Not run here: no
  Android SDK in this container (CI builds it).

## Panel 3.69 codes (branch `ccr-94a1e97e-wsl617`)
- `PanelLink.BARE_ONLY`: 10–40 digits (panel 3.69 makes 39-digit codes, > 128 bits; older accounts keep 19). The full
  `kanki-<id>-<code>` form already took up to 64. Test: `SubLinkTest.every_input_shape_is_read`.
- Not run here: no Android SDK in this container (Go cores: vet + `-race` tests pass).

## 1.45.1 (branch `ccr-94a1e97e-wsl617`, with panel 3.67.2)

Root cause of «the app fetches nothing» (1.45.0)
- `PanelTls.Pinned` was a plain `X509TrustManager` and called the system's two-argument `checkServerTrusted`. On a
  phone the system trust manager is the network-security-config one, which throws for that call whenever the config
  has a `<domain-config>` ("Domain specific configurations require that hostname aware checkServerTrusted…"); ours has
  one (cleartext probes). So every panel TLS handshake failed, on every host, before a byte was sent. Robolectric has
  no network-security-config, so the tests passed. Fixed: `X509ExtendedTrustManager` delegating to the hostname-aware
  check, and with no pins the platform socket factory is used untouched. Regression test: `SubLinkTest`.
- Also on the path: the page was never asked with the header (`fetch(url, null)` took the legacy `/sub/<code>`), a
  `/sub/h/<hash>` link or a bare code was refused at the login box, and hosts with a path (`/admin`, `/sub/`) or
  separated by new lines were dropped silently by the build.

Done
- `PanelLink.kt`: host normalization (`https://host[:port]`, path and trailing `/` dropped, `http://`/no scheme →
  https, user part refused), every input shape (`kanki-<id>-<code>`, bare digits, `/sub/<code>`, `/sub/h/<hash>`,
  `/sub/me?sub=`, `/api/config/…?sub=`, relay `:2053` links, `/sub/sub/`, RTL marks, Persian digits), `PanelError`
  with specific Persian messages (no hosts in build, DNS, network, TLS, pin, 401/404, relay 405/502, seal, parse).
- `SubscriptionApi`: `/sub/me` + `X-Kanki-Sub` + `X-Kanki-Device` + `X-Kanki-Seal: kseal1` on every host; 400/401/403/
  404/405 → `/sub/<code>` on the same host; then the next host (race, best reason kept). Bare code / hash: plain
  (unsealed) page, code taken from the page, then the normal sealed login. Same-origin HTTPS redirects only (max 3),
  8 MB body cap, sealed and plain answers both read; 200 pages that are not subscription pages are refused.
- `SecurePrefs`: AEADBadTagException / KeyStoreException / ProviderException / damaged blob → only the key blob, the
  Keystore entry and the sealed values go, a new key is made (login works again).
- Gradle: same normalization at build time, fails when `KANKI_PANEL_HOSTS` is set but yields no host, logs the count.
  Windows CI: the secret is split/joined into one `-X` value, fails the same way.
- Windows `internal/sub`: `link.go` (same rules), `/sub/me` + fallback, `Resolve` for bare/hash, same-origin redirects.
- UI: DNS bar under the Connect button (48 dp, active/selected/off), Smart mode stays selected (only a user pick
  changes the mode; the Smart tile stays usable while connecting), `limit_gb == 0` → `∞ / نامحدود`, theme cards drawn
  only with their own palette (text sample, mode dots, double border, radio semantics), server cells 48 dp with
  tunnel/direct badges, probes refuse to measure through the tunnel (no 4–5 s spikes), gaming list hides gms/gsf
  (always open) and Play Store/Chrome (always closed; `GameOnly` no longer adds Play Store), modes a plan lacks are
  dimmed and never open an empty sheet; the filter sheet opens on a tab that exists.

Secrets the CI needs
- `KANKI_PANEL_HOSTS` (Android + Windows builds): `https://host[:port]` entries, separated by commas, spaces or lines;
  a path after the host is dropped.
- `KANKI_PANEL_PINS` (optional): base64 SHA-256 SPKI pins, include the backup key.

## 1.45.0

Done
- kmix-core: protocol 3 Hello/HelloAck (gaming flag, rotating 8-byte hint, 10-min cap, dropped when the server goes
  silent), hint on non-KCP packets within MaxWire, single endpoint, second network silent until loss >0.4 % / jitter
  spike / silence, make-before-break port hop at 400 ms stall, proportional RLC (server 3.67 policy), faster loss
  reports in a game's first 3 s. Tests: obfs hint wire format, hop MBB + cancel, dual on/off, hello replay/foreign
  session, old-server backoff; integration suite against the real 3.67 server binary (`SRVBIN`, `HOSTIP`).
- Android: no panel domain in source (BuildConfig from `KANKI_PANEL_HOSTS`; optional SPKI pins `KANKI_PANEL_PINS`),
  code only in `X-Kanki-Sub` (`/sub/me`, config downloads; fallback to the old URL on older panels), HTTPS-only panel
  client with system CAs and no redirects, Keystore-wrapped encrypted preferences (names and values), 4 h offline-first
  cache, Xray fragment, OpenVPN and emergency-chat remnants removed, R8 resource shrinking, engine Mutex, strict
  gaming gate (games + gms/gsf + system DNS; Play Store/Chrome blocked with RST/ICMP), metered KANKI MIX tun,
  automatic game detection (prefix families), protected and staggered probes, UI polish (Part 4).
- Windows: panel hosts from `-ldflags -X kankivpn/internal/sub.PanelHosts=…` (CI secret), no domain in source.
- Panel 3.67.1 (kanki-panel, same branch name): `/api/config` reads the code from `X-Kanki-Sub`.

Secrets the CI needs
- `KANKI_PANEL_HOSTS` (Android + Windows builds): comma separated `https://host[:port]` origins.
- `KANKI_PANEL_PINS` (optional): base64 SHA-256 SPKI pins, include the backup key.

Notes
- SPKI pins are not in the source: Let's Encrypt keys rotate; without the secret the client uses system CAs + hostname.
- EncryptedSharedPreferences was not used (it adds Tink to the APK); `SecurePrefs` wraps a data key with the Keystore.
