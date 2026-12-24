# Every feature of the Android app, on Windows

A tick means that it's built. The last column says how it was checked:

- **robot**: `src/test/tour.txt`, which uses the real app with a real mouse and keyboard on a Windows PC at GitHub
- **test**: `src/test/kotlin/EngineTest.kt`, on the same PC
- **by eye**: seen working in pictures or while making it, but nothing checks it by itself

## Opening and playing

| | Feature | Checked by |
|---|---|---|
| [x] | Home screen: Choose from Videos (the phone's gallery), Browse files | robot |
| [x] | Video details: size, frame rate, codec, 8 or 10-bit, HDR | robot, test |
| [x] | 4K and 10-bit HEVC, H.264, and more formats than the phone | robot, test |
| [x] | Upright clips stay upright | robot, test |
| [x] | Play, pause, replay, time bar with exact frames | robot, test |
| [x] | Sound in time with the picture | not while playing, because the test PC has no speakers. Sound in exports: test |
| [x] | HDR clips play, with LUTs and sliders off and a message | test for export, by eye for the message |
| [x] | Clear messages for broken files, files without video, and missing files | robot, test |
| [x] | Tries again by itself when the graphics fail, then uses the processor | by eye |

## Looks

| | Feature | Checked by |
|---|---|---|
| [x] | Import one or many .cube LUTs, with clear messages for bad files | robot, test |
| [x] | LUT library: use, delete, remembered after closing | robot, test |
| [x] | Three example photos for each LUT | robot |
| [x] | Before/after line, with labels | robot |
| [x] | Strength, exposure, contrast and saturation, with the phone's exact colours | robot, test |
| [x] | Double-click a slider to reset it, and a reset button | robot |

## Stabilising

| | Feature | Checked by |
|---|---|---|
| [x] | Finds gyro data, and explains when there is none | robot, test |
| [x] | Stabilise button, smoothness | robot, test |
| [x] | Advanced: level horizon, one zoom, lens, gyro timing, reset | robot opens it |
| [x] | Lens list with search, remembered for each camera | robot |

## Saving

| | Feature | Checked by |
|---|---|---|
| [x] | Trim with two handles that show the frame | robot |
| [x] | Export in full size, 10-bit stays 10-bit, with sound | robot, test |
| [x] | The export looks like the preview | test |
| [x] | Progress ring, cancel, tick when it's done, clear messages | robot, except cancelling |
| [x] | Checks for free space first, and never leaves half a video behind | by eye |
| [x] | Watch it, and Show in folder (the phone's Share) | by eye |
| [x] | The original video never changes | test |

## The rest

| | Feature | Checked by |
|---|---|---|
| [x] | All animations: opening a clip, LUTs fading in, the first before/after sweep, buttons, sheets | by eye |
| [x] | Animations off when Windows' "Animation effects" is off | by eye |
| [x] | Credits and licences, working offline | by eye |
| [x] | The screen stays on while playing | by eye |

## Extra on the PC

| | Feature | Checked by |
|---|---|---|
| [x] | Resizable window, wide or tall like the phone, full screen with controls that hide | robot |
| [x] | Drag and drop for videos and .cube files | robot |
| [x] | Shortcuts: Space, arrows, Home, End, I, O, B, Ctrl+Z, Ctrl+Y, Ctrl+O, Ctrl+E, F, Esc, and F1 for the list | robot |
| [x] | Scroll to fine-tune, click a number to type it | robot |
| [x] | Right-click menus, hover effects, tooltips | robot, by eye |
| [x] | Progress on the taskbar, "Open with", remembers the window's size | by eye |

## Left out on purpose

- Vibrations, and anything about turning the phone or its system bars: a PC has none of these.
- Exporting in the background after closing the app. The app asks before closing instead.

## Not tested on a real PC yet

GitHub's Windows PCs have no graphics card and no speakers. So these are built, but nobody has seen them work yet:

- Decoding and drawing on a real graphics card. The processor does both in the tests.
- Exporting with NVIDIA, Intel or AMD. If one of them fails, the app tries the processor.
- Sound through speakers.
- Windows 11 Home itself. The test PC runs Windows Server 2025, which is built on Windows 11.
- Gyro data from an Avata 2, and a real D-Log M flight. The gyro clip is from a GoPro, and the D-Log M clip was made for testing.
