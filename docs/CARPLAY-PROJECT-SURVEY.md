# CarPlay sender projects: what DroidCar can learn from them

Survey of 2026-12-07. It compares other "phone as wireless CarPlay sender" projects with DroidCar's code to find
what would make more cars connect. "Evidence" is what the other project's notes claim; none of it was reproduced on
our devices.

Implemented the same day, none of it verified on a real car (details in AGENTS.md sections 5, 9 and 14): gaps 1, 2, 3,
5, the two-message part of 4, and from 6 only the new round when a car invites again after a failed one. Also the HEVC
form the CFMOTO needs, which this list missed. Not done, because no project shows it working by itself: trimming
everything outside the receive list (4) and long waits for the invitation by brand (6). Gaps 7 and 8 are cosmetic.

## Projects

| Project | Licence | Cars it reports | Use for us |
| --- | --- | --- | --- |
| [cfraz89/slipstream](https://github.com/cfraz89/slipstream) | Apache-2.0 or MIT (its Android Auto receiver: AGPL-3.0, do not copy) | CFMOTO 1000MT-X, two owners | iPhone captures with that bike, order of the Bluetooth link, hidden screen area |
| [fw867/hypercar](https://github.com/fw867/hypercar) | GPL-3.0 | BMW iD6 to iD9, VW ID.7 / Passat 2025, Audi MIB3, Mercedes MBUX, Toyota Wildlander (Hangsheng), motorcycle screen M2PRO; Citroen, Lincoln and Honda marked untested | one profile per head unit: which behaviour each needs |
| [wangxso/mcarplay](https://github.com/wangxso/mcarplay) | MIT | Chery Arrizo 8, VW Passat 2025 (partly) | waiting for the car to dial, CarPlay phone UUID, 32 B MFi |
| [jjuugk/CarPToCarL](https://github.com/jjuugk/CarPToCarL) | README says MIT, GitHub cannot classify the file: check before copying | Audi MIB3, BMW MGU-81 / EntryEVO / iD6 / iD9, GM Cinemo (varies) | messages some cars do not tolerate, artwork on Audi |
| [shaonialife/cardeck](https://github.com/shaonialife/cardeck) (upstream) | MIT | Audi and others | screen safe area; since November its protocol code is a closed `.so`, so only the Kotlin side can be ported |
| [iamr0s/carvex-carplay-research](https://github.com/iamr0s/carvex-carplay-research) | GPL-3.0 | none (analysis of the iPhone side) | facts about what an iPhone advertises |

GPL projects are read for facts unless the user decides otherwise (AGENTS.md section 1). MIT / Apache code needs its
notice in `NOTICE` and a header in the ported file.

## Gaps, most useful first

### 1. Let the car start the Bluetooth link (high)

Before this DroidCar dialled the car at once, disconnecting HFP / A2DP first, and sent marker + SYN as soon as any channel opens.
That is right for Audi MIB3 and wrong for many others:

| Car | Keep HFP / A2DP | Phone dials | Source |
| --- | --- | --- | --- |
| CFMOTO 1000MT-X | yes | only after 8 s; the car must speak first | slipstream |
| BMW iD6 to iD8.5, M2PRO motorcycle screen | yes | no | HyperCar |
| BMW iD9, VW Passat 2025 / ID.7, Mercedes, Citroen | yes | allowed | HyperCar |
| Lincoln (Yanfeng Visteon) | yes | no | HyperCar, untested |
| Chery Arrizo 8 (Desay SV) | - | refused within 43-127 ms, the car dials | mCarPlay |
| Audi MIB3, HyperCar's generic profile | no | yes; generic gives the car 8 s first | HyperCar |

Change: give the car about 8 s to dial in. After a silent hang-up or repeated refusals switch that car to a patient
mode (keep the profiles, stop dialling for about 30 s, answer instead of opening the link) and remember it per address.
Decide from behaviour, not brand, so cars that connect today keep their path. `Iap2LinkEngine.adapterResponder`
already implements the answering side. Wait at least 6 s for the first byte: the iPhone capture with the bike shows
that long a gap.

Candidates: issue #1 (CFMOTO), CarPlay on the RAV4, the later Bluetooth failures of issue #2 (VW).

### 2. Publish the CarPlay phone UUID (high, small)

`2d8d2466-e14d-451c-88bc-7301abea291a` tells a car that the phone supports CarPlay. An iPhone advertises it, and
slipstream, mCarPlay and HyperCar register it next to `...cafe`. DroidCar does not.

- Evidence for: an Arrizo 8 changed from "not supported" to "supported" after the record was added and the phone
  paired again. It then dialled in and showed the picture. The record was registered with root in that test.
- Evidence against: a second Arrizo 8 did not react.
- Open: whether Android also puts an app's 128-bit UUID into the inquiry response (EIR). The projects disagree.

The service must exist before pairing, and the car may cache its first verdict, so a test needs the pairing deleted on
both sides.

### 3. Respect the visible area of the main screen (high for the CFMOTO, also for odd-shaped screens)

DroidCar ignores `viewAreas` / `safeArea` of the main display. The CFMOTO draws its own instruments over the top of
the picture: slipstream hides 224 px at the top there and needed a manual preset, because one of the two bikes
reported too small a value. Upstream 0096837 reads `viewAreas[0].safeArea` and shrinks its launcher. Without this,
issue #1 would connect with the top row covered.

### 4. Do not send messages a car did not declare (medium)

The burst after authentication (`VirtualIap2Link.sendMib3BurstLocked`) always sends 0xA100 and 0xFFF0. CarPToCarL saw
BMW NBT Evo and GM Cinemo drop the event channel within 42-116 ms after them, as neither declares them. It leaves out
only those two, and for `wifiGen=NEW` everything outside the receive list except the identification, authentication and
0x4300 messages. Our rule "lists prove presence, never absence" stays for older cars (Audi 3315).

Candidates: BMW iD6, GM (Cadillac CT5 is still open).

### 5. Answer more subscriptions over Bluetooth (medium, small)

The Bluetooth control session answers 0x5000 and 0x5200. It ignores 0x4154, 0x4157, 0x4170 (call state) and 0xAE00
(power); the tunnel answers the first three. Real iPhones answer 0xAE00 with 0xAE01 (HyperCar).

### 6. Wait for the invitation where an open port means nothing (medium)

HyperCar waits for this connection's 0x4301 or ctrl invitation on BMW, VW, Mercedes, Toyota, Citroen and Lincoln.
DroidCar waits for the invitation for 4 s and then tries anyway. On a car that says nothing until it is ready, trying
early can spoil the round. The VW in issue #2 sent invitations every second after such a failure.

### 7. Cover art on Audi (low, cosmetic)

Audi's link table has no file-transfer session, so `fileTransferSessionId()` returns null and no cover is sent. An
iPhone sends it on the car's session 2, and the car asks first (CarPToCarL section 16).

### 8. Language in the burst (low)

The burst always says `zh`. CarPToCarL picks a language the car lists in 0x1D01 parameters 12 / 13.

## Already covered

Random first link sequence (Ford), 0x4301 arriving late, real Bluetooth address in 0x4300, MFi challenge length per
car, ports 7001 / 17000, IPv6 link-local endpoints, pre-HomeKit receivers, the Wi-Fi tunnel on MIB3.

## Second round (2026-12-08): logs of sessions that worked

Collected for issues #1 and #2 and the RAV4. Implemented the same day unless noted (AGENTS.md sections
5, 8 and 9), not verified on a real car. Not done: discoverability for BMW, the DENSO touch range.

### CFMOTO 1000MT-X (issue #1)

- A stock Nothing Phone (2a) with slipstream 0.7.3 (cfraz89/slipstream#3): both services published 22 s before the bike
  linked; 2.7 s after the link the bike opened `...cafe`, sent its marker and SYN within 225 ms, then identification,
  32 B challenge (608 B certificate), 0x4300 -> 0x4301 with an IPv6 link-local endpoint. Streaming 8 s after the link.
- slipstream docs: the bike opens iAP only on a **fresh** Bluetooth link. A link that was up before the service existed
  never carries it, so slipstream restarts Bluetooth through the shell (`cmd bluetooth_manager disable` / `enable`, at
  most twice) and never drops HFP / A2DP. A hang-up after 62 ms also happened to a real iPhone before the session that worked.
- DroidCar 1.47 log: service published 6 s after the link; three idle waits on an old link (50-90 s) without a dial;
  four dials, all after a reconnect, closed after 11-122 ms while we were only listening. So "the phone spoke first" is
  not the whole cause. Never tried yet: service first, fresh link, profiles left alone, no scan running.
- The bike reports AirPlay 475.8.2 and opens the Wi-Fi tunnel itself. A CarLetter module with the same version rebooted
  450-940 ms after RECORD because the phone sent the MIB3 detect and stream type 130; waiting for the car's own marker
  and leaving out type 130 fixed it, confirmed on the device (wangxso/mcarplay#223). DroidCar sends both to everyone.

### VW (issue #2)

- Certificate rule confirmed by two more cars: VW3161 with a 912 B certificate answers 20 B only, 32 B kills the link
  (wangxso/mcarplay#230); Toyota Wildlander with a 613 B certificate answers 32 B on the Wi-Fi tunnel after 0.4 s.
- Passat VW4211 (mCarPlay `CtrlInviteGate`): 5 of 7 connections were closed right after the session SETUP, all without a
  fresh invitation; the two that worked followed one by 7 and 13 s, a 42 s old one failed. Count the grace (3 s) from the
  moment our advertisement is visible; a re-announcement in between restarts it.
- VW4131 / VW4211: an invitation **while streaming** asks for a new session; ignored, the car ends it after about 18 s.
  The issue #2 log has one invitation per second during the round that started without one.

### Toyota / DENSO (RAV4, "CAR MULTIMEDIA", hotspot `Smartphone_connect_...`)

- Wildlander (sister model, Hangsheng unit, same model text and hotspot name pattern, fw867/hypercar#171): wireless
  CarPlay works. The phone dialled `...caff` 70 ms after the car's Bluetooth connected and stayed silent; the car sent its
  marker after 0.1-2.4 s. Dialled later on an old link the same car accepted the channel and said nothing for 9 s.
- The car asks once which projection to use; Apple CarPlay must be picked within 8 s, later under its phone-connection menu.
- Subaru Outback with a DENSO unit (fw867/hypercar#40, #154): the car dials `...cafe` and speaks first (60-630 ms), but
  only after its phone connection mode was switched to CarPlay by hand. Its first session may list only 0xEA02; it then
  drops the link and dials again for the real one. Its touch range is 0-32767, not pixels, and `/info` answers 455.
- BMW (fw867/hypercar#195, #244): the car dialled only while the phone was discoverable. Not seen on Toyota.

## Third round (2026-12-08): projects not read before, first connection only

Read from code and notes, nothing reproduced. Points 1 and 2 (without the byte-swapped UUID) were implemented the same day
(AGENTS.md section 5), not verified on a phone or car.

| Project | Licence | What it adds |
| --- | --- | --- |
| [0312birdzhang/harbour-sailplay](https://github.com/0312birdzhang/harbour-sailplay) | GPL-3.0 | Sailfish sender tested on Toyota HSAE units; notes on Levin, Wildlander, Honda Civic, Fiat (Marelli) |
| [jsntsch/CarplayAPK](https://github.com/jsntsch/CarplayAPK) | MIT for its own code (the firmware extracts are not) | Buick Info 3.6 firmware: how the car decides that a phone is a CarPlay phone |
| [jiuzihe36/carbridge](https://github.com/jiuzihe36/carbridge) | MIT | Desay T1E firmware, set of Bluetooth services the car recognised |
| [LSJKC/carlife-to-carplay](https://github.com/LSJKC/carlife-to-carplay) | own licence: facts only | Buick, compared with an iPhone sysdiagnose of the same car |
| [hatak30/cp-bridge](https://github.com/hatak30/cp-bridge) | GPL-3.0 | Sender run on a BMW i8 (NBT Evo), source published since: that car answers a speech SETUP with 400 and ends the session while the media stream is open, and sends each wheel PLAY press twice about 20 ms apart. Applied 2026-12-30 (`audio/CarSource`, `endsMediaForVoice`) |
| pavunato/CarDroid, is-hp-is-mad/carplay-carwith-plugin, Abeiwang/CarDeck | - | nothing new, or derived from upstream |
| StrivingRabbit/colorplay-next, zhouhuan1005/CarWith2CarPlay | GPL-3.0 | HyperCar derivatives |

### 1. The phone must be discoverable while it waits (high)

- Apple's specification, as quoted by CarplayAPK: a CarPlay phone carries `2d8d2466-...` in its inquiry response (EIR) and a
  car may use that to tell it from an ordinary phone. The Buick firmware has that UUID in its Bluetooth search code; the
  project concludes that this is the only way to become a wireless CarPlay device there.
- The projects disagreed on whether Android can do it. AOSP main settles it: `btif_sock_sdp.cc` puts the UUID of every
  app RFCOMM service into the EIR (`bta_sys_add_cust_uuid`), `bta_dm_act.cc` writes the 128-bit list. CarplayAPK's
  claim that only 16-bit UUIDs fit is wrong for AOSP main; vendor stacks can differ (ColorOS reports: hypercar#239, #243).
- The EIR is only sent while the phone is **discoverable**. DroidCar never asked for that until then, so it happened only while
  Android's own Bluetooth page was open.
- BMW, same phone, car, app and pairing (fw867/hypercar#244): window expired = four links of 0.3-0.4 s and no dial; window
  open = the car dialled `...cafe` 4.6 s after the link. Shizuku was also not ready in the failed round, so not a pure A/B.
- HyperCar opens it from the shell (`BluetoothAdapter.setDiscoverableTimeout` + `setScanMode`), else with Android's own
  prompt (`ACTION_REQUEST_DISCOVERABLE`). Whether the S24 allows the shell call is not checked.

### 2. More iPhone Bluetooth services (medium, unclear which one matters)

carbridge publishes `02030302-1d19-415f-86f2-22a2106a0a77` (Wireless iAP v2) and a byte-swapped `00000000-cade-defa-...` next to
our two, and its car then listed the phone as supporting wireless CarPlay. Sailplay publishes the first as well. No A/B exists.

### 3. The car caches its verdict (known, now with firmware evidence)

Two firmwares keep the paired phone's type. A car that paired before our services existed may never ask again; deleting the
pairing **on the car** is what clears it. Stays a fallback step, not a first one.

### 4. Video form (later stage)

A Honda Civic showed a picture only with iPhone-style frame headers (time, size, key-frame flag on every packet), the
form DroidCar uses for the CFMOTO only. Wildlander / Desay closed the session 4 s after the first key frame and
Sailplay went back to the old form for them, unverified. So no general switch.

### Reports close to ours

- RAV4: "Pixel 7 Pro + Toyota bZ3X" is listed as working (fw867/hypercar#160, one line, no log). A Levin closed RFCOMM
  before sending a byte, as the CFMOTO does; Sailplay suspected the missing iAP2 UUID in its EIR, unconfirmed.
- Issue #2: the same reporter tried HyperCar (fw867/hypercar#251). Silent dial with HFP / A2DP kept: the car spoke after
  138 ms and sent its Wi-Fi credentials about a second later; that round failed joining the Wi-Fi. They mention one earlier
  connection with a black screen, without a log. So Bluetooth is not that car's problem.

## Fourth round (2026-12-09): issue #1 again and issue #3 (BMW F20, iDrive 6)

About 35 more senders, receivers and firmware notes were searched, the ones below read in detail. Facts from their code and
notes, nothing reproduced. Implemented the same day, unverified on a car (AGENTS.md sections 5 and 9): calmer Bluetooth restarts
and dials, one RECORD on iDrive 6, the Bluetooth capture. Not done: dropping HFP / A2DP while waiting, insecure RFCOMM.

| Project | Licence | What it adds |
| --- | --- | --- |
| [tomislav177/x1-drive](https://github.com/tomislav177/x1-drive) | none: facts only | Samsung S25 (Android 17, no root) to BMW X1 F48 EntryNav2, works |
| [jjuugk/CarPToCarL](https://github.com/jjuugk/CarPToCarL) `docs/archive/bmw-fork-port-20261108.md` | check before copying | BMW G38 NBT Evo, 670 s of streaming |
| [blazinsheath/highland-mirror](https://github.com/blazinsheath/highland-mirror) | Apache-2.0 / MIT | slipstream fork, Samsung S25+ to a CFMOTO U10 (a different dash) |
| [LordixDemon/pixel-carplay-watch-bt](https://github.com/LordixDemon/pixel-carplay-watch-bt) | check before copying | AOSP patches for NBT Evo: Audio bit in the class of device, CarPlay records first in SDP, channel 19 |
| [joeyQuery/MHI2-wirelessCarPlay](https://github.com/joeyQuery/MHI2-wirelessCarPlay) | none: facts only | receiver firmware (MH2p): checks EIR and SDP of the phone before any iAP2 |
| [wangxso/mcarplay](https://github.com/wangxso/mcarplay) `docs/DIAGNOSTICS.md` | see above | reads a Bluetooth HCI capture: who opened the link, EIR, SDP queries of the car |

### CFMOTO 1000MT-X

- The hang-up without a byte is known: slipstream's early versions got it after 20-411 ms, a real iPhone after 62 ms. It
  is not proof of a refusal.
- In the first captures the bike spoke only on a Bluetooth link it had opened itself. Later runs contradict a strict
  rule: 9 of 17 working runs followed a page by the phone, all within 0.9 s.
- The bike withdraws `...caff` after a failed or ended session; restarting the bike republishes it. Once it took one
  restart per session. In the issue #1 log one dial was accepted and the next six refused within 50-250 ms, which fits.
- Five fast Bluetooth cycles made the bike stop answering; every 20-60 s did not. Our eight restarts in a row may do harm.
- The verdict "CarPlay phone" is probably made at pairing and kept.

### iDrive 6 (NBT Evo) and EntryNav2

- "Apple CarPlay not supported" is decided from EIR / SDP before iAP2. All three phone services must be up before pairing;
  a verdict from an earlier pairing stays until the phone is deleted **in the car**. In the issue #3 log the car was first
  connected while CarLife was selected, so without our services.
- The car dials `...cafe`. x1-drive leaves the phone's own dial off, HyperCar dials at most once.
- HFP / A2DP is contradictory: CarPToCarL keeps dropping them until the car has dialled, x1-drive drops them once before
  listening, HyperCar leaves them up. All three report working cars.
- x1-drive listens with the insecure RFCOMM call by default; CarPToCarL and slipstream use the secure one, so it is not
  required everywhere.
- Second RECORD: on NBT Evo it closes the event channel after 3-17 ms. Audio SETUP has to come before the only RECORD
  (HyperCar `nbtAudioFirst`, CarPToCarL `StreamOrderMemory`). DroidCar sent two until 2026-12-09.
