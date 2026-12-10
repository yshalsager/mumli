# Engine and model reference

Sizes, hashes, architecture, and exactly what each file is.

---

## The engine

| | |
|---|---|
| Name | `tinyasr` |
| Upstream | <https://github.com/dkaraush/tinyasr> |
| License | GPL-3.0-or-later |
| Language | Rust (`edition 2024`), no dependencies, `panic = "abort"` |
| Architecture | Zipformer-style streaming transducer, RNN-T / TDT, with an end-of-turn (EOU) head |
| Front end | 80-bin log-mel fbank, 16 kHz mono |
| VAD | Silero VAD v5, ONNX, run in-process |
| Chunk | 320 ms (16 encoder frames x 20 ms); streaming text is always greedy |
| Full-context | beam search, default width 4; used by the silence-aware re-decode and by whole-file mode |
| Threading | the bigger steps split over N threads, **bit-identical for any N** |
| Pinned revision | `d3834d1ef2eaee087522bed93b2a01e93cf98518` |
| C ABI | `include/tinyasr.h`, enabled with `--features c-api` |
| Android artifacts | `aarch64-linux-android` static lib → `app/src/main/cpp/prebuilt/arm64-v8a/libtinyasr.a` (27 MB) |

### Interface (what the app calls)

```
tinyasr_load(asr, asr_len, vad, vad_len, err, err_len) -> models*   // NULL + err on failure
tinyasr_free, tinyasr_version, tinyasr_chunk_ms
tinyasr_lang_count, tinyasr_lang
tinyasr_set_threads, tinyasr_set_parallel_for
tinyasr_session_new/push/finish/lang/free        // live
tinyasr_file_new/next/lang/progress/free         // whole recording
```

Events come back as JSON:

```json
[{"type":"commit","words":[{"text":"Hello,","start":0.52,"end":0.90}]}]
[{"type":"partial","open":[...],"tail":[...]}]
[{"type":"language","lang":"uk"}]
[{"type":"eou","at":3.1,"p":0.93}]
```

`join: true` on a word means "no space before it" (Khmer syllables, Chinese
characters).

---

## The model packs

Packs come from upstream's [`models/`](https://github.com/dkaraush/tinyasr/tree/d3834d1ef2eaee087522bed93b2a01e93cf98518/models)
folder at the pinned revision (GPL-3.0-or-later, gzip-compressed there; sizes
below are **uncompressed**). `scripts/build-engine.sh` unpacks the ones the
`full` flavor bundles; the rest can be imported in the app. The engine reads
**TZF1-TZF7**, so every pack below loads. `ar.tzf` and `en-ru-uk.tzf` are the
ones Mumli bundles.

| File | Languages | Bytes | Generation | SHA-256 |
|---|---|---:|---|---|
| `ar.tzf` | ar, ar-EG, ar-Levantine, ar-Gulf, ar-IQ, ar-MA, ar-DZ, ar-TN, ar-LY, ar-SD, ar-YE, ar-MR | 47,732,701 | TZF7 | `9d7104277ee5cb5e6e2b66ad135ea1eea841ea43b1eb4108227e1ad47bcfaf41` |
| `bg-sr-hr-bs-sl-mk.tzf` | bg, sr, sr_latn, hr, bs, sl, mk | 41,178,617 | TZF7 | `e368b3d48c6cf6d33f7b601eda3eed32c29240ac84ee03950daedcc41e4f9eb3` |
| `en-es-it-pt.tzf` | en, es, it, pt | 36,923,569 | TZF3 | `93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3` |
| `en-fa.tzf` | en, fa | 34,619,127 | TZF3 | `35464d05b0f542c898a1194fb7d5abcb99f2743760abcf4dc48934e08a0583c8` |
| `en-km.tzf` | en, km | 34,618,350 | TZF3 | `5ab914b9d8e694ebfbb97483e732b0988ba2921baf4d36ce65f75182ca8d92d1` |
| `en-ru-uk.tzf` | en, ru, uk | 38,257,705 | TZF3 | `78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69` |
| `fr-de.tzf` | fr, de | 37,013,290 | TZF5 | `18d414e8063fc51930fde88790432d1072043f8a23962c494371471d3cdbb4dc` |
| `he.tzf` | he | 42,249,722 | TZF7 | `5e31c234cc34fa53237b0064ddf077f2d82379948b7897390817b63c9e6e02bf` |
| `hi-mr-ur.tzf` | hi, hi-Deva, mr, mr-Deva, ur | 42,916,681 | TZF6 | `8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133` |
| `id-ms.tzf` | id, ms | 37,020,915 | TZF4 | `6cf71c6dff66da4e56b82cba4aa1b2042674cd3da3ba599e84e9fdf9b3533b3b` |
| `ja.tzf` | ja, ja-Hira, ja-Kana | 43,302,166 | TZF7 | `a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8` |
| `kk-ky.tzf` | kk, ky | 42,249,396 | TZF7 | `2dce9c0f3a86b492bede03780d778683b8dc8382beffb61c634d0449a6e02354` |
| `ko.tzf` | ko | 42,241,406 | TZF7 | `e35c44fd5da9f41daed7a7a2f18ef5cf3c00946a828de698258a28dce367dc4b` |
| `my.tzf` | my | 40,117,529 | TZF7 | `98a6517d220300f8fe9ff2a40b54097a0157149f2efbdf3bc453377b4c65ea09` |
| `nl-sv-no-da-is-af.tzf` | nl, sv, no-Bokmål, no-Nynorsk, da, is, af | 42,774,575 | TZF7 | `e1e95c3cee91f2c3f812ef772588260b91312858924b791976af831baa1604be` |
| `pl-cs-sk.tzf` | pl, cs, sk | 39,697,123 | TZF6 | `85fe86f3c4dd21c290d8e564def1b3c0b45c92590a39f17baf3205d16189ca84` |
| `silero_vad.onnx` | — (VAD, required) | 2,204,103 | — | `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31` |
| `th-lo.tzf` | th, lo | 41,183,271 | TZF7 | `2d80ed75a6ac3e7e7bf7a584f8ec3c879e82f100e5d0a5559147623e1764a42e` |
| `tinylid.bin` | — (language ID, built in) | 4,438,743 | — | `866dcbc28e0c02df2ef06bed564d0b94ccb7c680baa835fcc3f06ab01e7c123b` |
| `tinypar.tpar` | — (paragraph model, not used by Mumli) | 809,036 | — | `0a1d94dd4580a67ba3a38946ff66681e2640bf02e411604410a12b6103896ac9` |
| `tr-az.tzf` | tr, az | 37,020,527 | TZF4 | `7026d94521e77c9a85daa14a24a5b255cb27fce9455de2bb4d1c92a3ff2cd3e6` |
| `uz.tzf` | en, uz-Latn, uz-Latin-Russian, uz-Cyrl | 39,151,265 | TZF3 | `1d792a998e99f902e9fb5222efcbf9c0672bcd933f7b547f796dc5e29586058a` |
| `vi.tzf` | vi | 41,179,177 | TZF7 | `6c4f2ad58ad6444bae8c636c98d0ed6ef8305f266bac5769d948dcb366ade31f` |
| `zh.tzf` | zh-Hans, zh-Hant | 49,852,403 | TZF6 | `77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd` |

Language codes are read from each pack's header. Packs can be monolingual or omit
English; the Arabic TZF7 pack has Arabic plus dialects and no English decoder.
`tinylid.bin` (60 classes including `ar`, `en` and `other`) is built into the app;
the keyboard uses it only for requested multilingual switching and does not
combine separate packs into a code-switching model. See
[keyboard dictation](KEYBOARD_DICTATION.md).

### Container: TZF

Little-endian, self-describing, verifiable in ~40 lines of Python.

```
"TZF" + generation byte
u32 n_settings     ; n x (u16 key_len, key, i32 value)
u32 n_text         ; n x (u16 key_len, key, u16 val_len, val)   -- TZF3+
u32 n_tensors      ; per tensor: name, integer flag, dims[], and either f32
                   ; data or int4/int8 codes grouped with per-group scales
u32 n_pieces       ; n x (u16 len, piece)   -- the token inventory
```

Settings worth reading:

| Key | Meaning |
|---|---|
| `n_langs` | how many languages the pack carries |
| `lang_size` | per-language token block size (1024 typical) |
| `shared` | size of the shared prefix block (English lives here) |
| `vocab` | `shared + n_langs * lang_size` at most |
| `chunk`, `left_context` | streaming geometry |
| `n_stacks`, `encoder_dim.N`, `num_heads.N`, `downsampling_factor.N` | the Zipformer stack |

Language codes and writing rules come from `lang.K`, `lang.K.full_stop`,
`lang.K.own`, `lang.K.units`, `lang.K.ends` (TZF3+). **TZF2** packs instead use a
fixed table (`en ru uk es it pt uz fa km`) and carry no text settings; they still
load.

### Why "en" is first in older packs

The older multilingual packs begin with a **shared English block**, so
an input has a path to English text. That is why their within-pack competition
can readily land on `en`, and why the app pins a language by default. This does
not apply to upstream packs such as Arabic TZF7, which has no English decoder.

### Memory

A resident pack is roughly `30-40 MB` of weights plus working buffers; peak RSS
while loading `en-ru-uk` measured at **~93 MB** on x86-64. The app therefore
keeps exactly **one** pack loaded at a time.

---

## Audio path in the app

```
file  → MediaExtractor/MediaCodec (or a direct WAV reader) → 16 kHz mono float
mic   → AudioRecord 16 kHz PCM16 → float → 100 ms chunks → session_push
```

The engine wants mono `f32` in `[-1, 1]` at exactly 16 kHz; everything else is
converted (linear resampler, downmix).
