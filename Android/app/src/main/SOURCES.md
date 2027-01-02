# In-app sound sources (G-304)

All five audio files in `Android/app/src/main/res/raw/` are **original procedural syntheses** for Grocery (`sormazi/grocery`), mono 44.1 kHz 16-bit PCM WAV. No third-party samples or recordings are used; free for commercial use with no attribution required.

`tools/soft-sounds.py` makes them. Send, receive and land are the first typewriter sounds (in git at `ca93928`, made with Python stdlib), muffled and quieter. Check and claim are new, computed from sine waves. The file names stay, so nothing in the app changes.

| File | Family | Moment | Duration | Size |
|---|---|---|---|---|
| `res/raw/feel_typewriter_land.wav` | soft keys | land | 90 ms | 7980 B |
| `res/raw/feel_typewriter_check.wav` | felt | check | 195 ms | 17242 B |
| `res/raw/feel_typewriter_send.wav` | soft keys | send | 122 ms | 10802 B |
| `res/raw/feel_typewriter_receive.wav` | soft keys | receive | 100 ms | 8862 B |
| `res/raw/feel_typewriter_claim.wav` | felt | claim | 245 ms | 21652 B |
