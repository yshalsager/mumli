# Test fixtures

`arabic.wav` (16 kHz mono) is the passage below, synthesized by eSpeak NG 1.51, from
tinyasr-python's test fixtures and resampled. No third-party recordings or hosted voices are
used. It is distributed with this project under GPL-3.0-or-later.

```sh
espeak-ng -v ar -a 160 -s 175 -w arabic.wav 'السلام عليكم ورحمة الله وبركاته. أهلا وسهلا بكم في هذا اللقاء. أهلا بكم جميعا. بسم الله الرحمن الرحيم.'
ffmpeg -i arabic.wav -ar 16000 -ac 1 -c:a pcm_s16le -map_metadata -1 -fflags +bitexact -flags:a +bitexact arabic-16k.wav
```

Tests use it to compare runs of the recognizer, not to measure accuracy.
