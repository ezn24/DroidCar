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
