# Car UI of navigation apps on the car screen (Car App Library host)

Status: phases 1, 2 and 4 implemented 2026-12-03 (builds, lint and unit tests pass, installed on the S24 as 1.44.250); not yet tried on the bench. Phase 3 became one switch ("car UI for the map") instead of separate "(car)" picker entries; phase 5 depends on the patched Maps' `NativeCarService`. Source: AARE 1.6.0 (`reference/AARE`, GPL-3.0; porting AARE
was allowed by the user on 2026-11-27). Credit in `NOTICE` and a header in every ported file.

## Goal

When the user picks a navigation app's car version (e.g. "Waze β (car)", "Google Maps Morphe (car)") as the map,
the dashboard map tile and the fullscreen map show that app's Android Auto car UI instead of its phone UI: the map
the app draws, **plus** everything the host draws from its templates (user decision: none of it can be left out):

- map buttons (action strip / map action strip: recenter, zoom, mute, ...), pan
- search box with the car keyboard, destination / recents / category lists, place details (pane)
- navigation cards: turn card with lanes and junction image, next step, trip ETA / distance, travel estimates
- alerts, toasts, message / long-message / sign-in templates the app may show

Why it works without root: the patched apps (`com.waze.morphe`, `org.ungoogled.android.apps.maps.microg`) expose a
`androidx.car.app.CarAppService` (category NAVIGATION) that accepts any host: Waze's own service with host
validation switched off (Forsigh "Accept AARE as car host"), Maps through the patch's adapter
`patches.maps.gearslip.NativeCarService` ("Native navigation for any Android Auto host"). Any other app that accepts
non-Google hosts works the same way.

## What gets ported, what does not

| AARE | Lines | Plan |
|---|---|---|
| `host/CarAppConnection.kt` | 758 | Port. Bind, handshake, API level, ICarHost / IAppHost / INavigationHost / IConstraintHost / ICarHardwareHost, template fetch, surface callback, trip. `car.CarData` replaced by a small DroidCar source (location from the phone, no vehicle data). |
| `host/templates/*` | ~4,000 | Port as is (Compose renderers for every template). |
| `host/CarAppScreen.kt` | 256 | Port: one hosted app = surface + template layer + alert. |
| `host/CarAppCatalog`, `AppQuirks`, `TemplateQuirks`, `IconLoader`, `CarHardwareResults` (reduced), `HostEnvironment` | ~500 | Port. |
| `ui.theme` / `ui.car.carClickable` bits the templates use | — | Small shims in DroidCar (car colours, car dimens scaled to the stream, click with press feedback). |
| `host/CarRuntime.kt` (1,138) and AARE's shell (`ui/`, `car/`, `media/`, home, mirror, notifications) | ~17,000 | **Not ported.** DroidCar already has its own launcher, dock and media; a thin DroidCar runtime (~300 lines) takes CarRuntime's place for one app at a time. |
| `host/projected/*` (Google's private projection protocol) | ~480 | Not ported: needs root + Xposed, and the patched Maps no longer needs it. |

Estimate: ~5,500 ported lines + ~800 new lines, plus the `androidx.car.app` dependency (adds to the APK).

## How it fits into DroidCar

1. `carapp/` package: the ported host, `CarAppMapActivity` (Compose) and the runtime.
2. `CarAppMapActivity` launches on the map virtual display like any map app: same display, same dashboard tile /
   fullscreen geometry, same touch injection (the templates are ordinary Compose views, so taps, list scrolling and
   map drags arrive as normal touches). The app's map surface is a SurfaceView inside it; drags / pinch / taps on the
   map go to the app through `ISurfaceCallback` (onScroll / onScale / onClick), as Android Auto does.
3. Map picker: apps with a `CarAppService` in category NAVIGATION get an extra "(car)" entry; picking it opens
   `CarAppMapActivity` for that app. Default-map logic, map switching and the parked-map-on-disconnect rule treat it
   like any other map task.
4. Route guidance: `INavigationHost.updateTrip` (maneuvers, lanes, distances, ETA) feeds `CarRouteGuidance` directly
   while a car app is the active map, instead of reading the screen (cluster / HUD / alt screen card get exact data).
5. Knob: template focus works through `KnobFocus` like DroidCar's own screens (later step if needed).
6. Day / night: follow DroidCar's car theme; car dimensions scale with `DashMetrics.scale`.

## Phases

1. Dependency + port `CarAppConnection` and the shims; bring up Waze's map surface on the map display (proves the
   handshake and surface on the S24 + ChairPlay).
2. Port `templates/*` + `CarAppScreen`: map buttons, navigation cards, lists, search + keyboard, pane, alerts.
3. Map picker "(car)" entries, default map, map switching, disconnect / reconnect behaviour.
4. `updateTrip` -> `CarRouteGuidance`; turn card / lanes on the cluster from the app's own data.
5. Google Maps Morphe through the adapter service (verify it starts and draws without the projection path).
6. AGENTS.md, NOTICE, docs.

## Open questions

- Package names of the patched apps differ from the store ones: DroidCar's map lists and nav sources match
  `com.waze` / `com.google.android.apps.maps`; the car entries come from the CarAppService query, so they need no
  hard-coded names.
- The car-app host needs location for apps that ask the host for the car's GPS; DroidCar answers from the phone.
