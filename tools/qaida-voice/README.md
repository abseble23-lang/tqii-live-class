# Qaida built-in AI voice

`web-qaida/audio/` holds one Opus clip per sentence the Qaida book can speak (Bangla + English),
and `manifest.json` maps each sentence (normalised with `vkey()` from index.html) to its clip.
The book plays these clips first and falls back to the phone's own voice only for a sentence without a clip.

Voices: AI4Bharat Indic-TTS FastPitch + HiFi-GAN (MIT licence), `bn` and `en` models, male speaker.

Regenerate after changing lesson text:
1. `node extract.js ../../web-qaida/index.html` → `sentences.json`
2. Download `bn.zip` and `en.zip` from https://github.com/AI4Bharat/Indic-TTS/releases/tag/v1-checkpoints-release into `model/`
   (set `speakers_file` in each fastpitch config to the local `speakers.pth`, saved as `config2.json`).
3. `pip install coqui-tts num2words torch` then `python synth.py sentences.json ../../web-qaida/audio`
   (resumable; only new sentences are generated).
4. `node cover.js ../../web-qaida/index.html ../../web-qaida/audio/manifest.json` should report no misses.

## Recording page (`admin/qaida-record/`)
The reader sees the app's own page, reads line after line, and the page cuts one clip per line at each pause. Clips are saved as
`bn/<number>-2.wav` in the `qaida-voice` bucket: 0-4999 = place in `sentences.json`, 5000+ = place in `web-qaida/audio/arabic.json`
(cells with only Arabic; run `arabic.js` after the book text changes). `use_recordings.json` says per language whether the
recordings play in the app. While it is `false` they stay saved online and the AI voice plays.
