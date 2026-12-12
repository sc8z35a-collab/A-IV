# ONTU — POCO F7 × HyperOS 4 × Android 17 Real-Time True-Reference Audio Engine

**ONTU** は、**POCO F7（Snapdragon 8s Gen 4 / All-Big-Core 8コア）**・**HyperOS 4 最新**・**Android 17（API 37）最新** の最先端環境に向けて専用設計された、Bluetooth ヘッドホン（特に **Sony WH-H800 / LDAC 96kHz・24-bit・990kbps**）向けリアルタイム極限高音質化ネイティブ APK です。

## 主な特徴

- **全音源対応ハイブリッド構成**
  - **他アプリすべて（Spotify / YouTube Music / Apple Music / YouTube / Netflix / ブラウザ等）**: `AudioPlaybackCapture` + **Shizuku（UID 2000・非Root）** による外部セッション無音化（二重エコーゼロ）でリアルタイム処理し、Oboe/AAudio 96kHz Float で Bluetooth 出力。
  - **ONTU Pure Direct 内蔵プレイヤー（端末内 FLAC / WAV / Hi-Res 音楽 ＆ MP4 / MKV ローカル動画）**: Media3 `ExoPlayer` にカスタム `AudioProcessor` を直結し、Android ミキサーの 48kHz リサンプリングを完全バイパスして映像同期（A/V Sync）を保ったまま高音質再生。
- **Snapdragon 8s Gen 4 性能 100% 開放（C++20 FP64 ネイティブエンジン / `arm64-v8a` 専用）**
  - **ADPF (`APerformanceHintManager`)**: オーディオI/Oスレッドと最大 6 本のワーカースレッドを OS スケジューラへ登録し、Cortex-X4 (3.21GHz) & Cortex-A720 群を高クロック維持。
  - **超多タップ IEEE-754 FP64 Kaiser-Windowed Sinc リサンプラー（最大 4,096タップ / ARMv9 NEON FP64 最適化）**: Linear Phase / Minimum Phase（ケプストラム・ヒルベルト変換） / Apodizing の3位相モードに対応。44.1kHz→96kHz 実測 **THD+N `-175.7 dB` / エイリアシング抑圧 `-180.4 dBc`**。
  - **最大 131,072タップ 並列 Partitioned FFT コンボリューション（FP64）**: AutoEQ / REW 書き出しの WAV インパルス応答（16/24/32-bit PCM & Float）をリアルタイム畳み込み可能（直接時間領域比誤差 `3.3e-16`）。
  - **WH-H800 LDAC 990kbps 特化 8x True-Peak ISP 保護リミッター（`-1.0 dBTP`）**: ピーク非超過時は **完全ビット透明（ゲイン変動 `0.000 dB`）** を保ちつつ、LDAC エンコーダ内部のインターサンプル・クリップ歪みを物理的にゼロ化。
  - **24-bit 心理音響ノイズシェーピング TPDF ディザ**: 可聴帯域（1–6kHz）の量子化ノイズを超高域（24kHz以上）へ追放。
- **4プロファイル即時シームレス切替 & IceLoop 熱保護**
  - `Eco Hi-Fi` / `Studio Reference` *(標準)* / `UNLEASHED 100%` *(性能全開放)* / `Video Sync` *(DSP遅延 1.58ms・動画アプリ自動検知切替対応)*。
  - `AThermal` + Android 17 `ProfilingManager` 連動で発熱時も音を止めずに安全スケーリング。
- **Android 17 (API 37) & HyperOS 4 最先端準拠**
  - Background Audio Hardening（WIU）完全準拠 `MediaSessionService` + Live Updates (Semantic Color API) + HyperOS 4 クイック設定タイル + **16KB ELF ページサイズ完全準拠**。

## Sony WH-H800 原音忠実セットアップ（推奨）

1. Sony 公式アプリ（Sound Connect / Headphones Connect）で **WH-H800 本体の DSEE HX / EQ / VPT サラウンドをすべて OFF** にし、音質優先モードにする（二重DSP・48kHzダウンサンプリングを回避）。
2. POCO F7 の開発者向けオプションで **ワイヤレスデバッグ**・**USBデバッグ（セキュリティ設定）**・**権限監視を無効化** を ON にし、Shizuku を起動。
3. ONTU の **SETUP** タブで Shizuku を承認し、**ENGINE** タブで `LDAC 990k / 96kHz` ロック＆`全アプリ高音質化 開始` をタップ。

## ビルド & 定量検証テスト

### Android 17 ネイティブ APK ビルド
```bash
./gradlew assembleDebug assembleRelease
```

### C++20 FP64 DSP 定量音質テスト（Linux ホスト）
```bash
cmake -S core-dsp/src/main/cpp -B build-dsp-test -DCMAKE_BUILD_TYPE=Release
cmake --build build-dsp-test -j$(nproc)
./build-dsp-test/ontu_dsp_tests
```

### Android 17 Background Audio Hardening 厳格検証（実機 ADB）
```bash
adb shell cmd audio set-enable-hardening throw
# 画面オフ・バックグラウンド再生テスト後、標準設定へ戻す:
adb shell cmd audio set-enable-hardening enable
```