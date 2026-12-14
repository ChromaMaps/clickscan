# START HERE (new chat)

ClickScan v0.8.1 (versionCode 18). Package id `com.geodesk.scan`. Kotlin / Compose / Room / CameraX / slim OpenCV (`:opencv`, prebuilt .so files included) / ML Kit OCR via Play services.

**Build in a fresh Claude workspace**
1. Unzip, then `cd ClickScan`.
2. Android SDK at `/opt/android-sdk` (write `local.properties` with `sdk.dir=/opt/android-sdk` if missing). Needs platform 34 and build-tools; JDK 17+.
3. If Maven Central is blocked: `mkdir -p ~/.gradle/init.d && cp tools/workspace/central-mirror.gradle ~/.gradle/init.d/`.
4. Low-RAM build (7 GB / 2 cores):
   `./gradlew --console=plain --no-daemon -Pkotlin.compiler.execution.strategy=in-process --max-workers=1 -Dorg.gradle.jvmargs=-Xmx4g :app:testDebugUnitTest :app:assembleRelease`
   Run it in the background and poll; it takes ~7 min.
5. APK to send: `app/build/outputs/apk/release/app-arm64-v8a-release.apk`.
6. Signing: `signing/` holds the keystore used for debug and release. Keep it, or phone updates won't install over the old app.

**Rules that have bitten before**
- Room schema is locked at VERSION 1 (SchemaLockTest). Any entity change needs a migration plus a version bump.
- Bump `versionCode` / `versionName` in `app/build.gradle.kts` for every APK you deliver.
- When script-editing Kotlin files, assert that each old string is found exactly once.
- User doesn't want: auto capture, GPS/field stamps, report templates, To Word, QR scanner, fingerprint lock, stamps, PDF passwords, expense sheet, book split.
- Image tuning is measured with `tools/scan-lab` (Python mirrors of DocEnhancer / EdgeDetector). Change both versions together.

# GeoDesk Scan: Handoff for Claude + Android Studio

A CamScanner-style document scanner for Android. Kotlin, Jetpack Compose, Room, CameraX, OpenCV, ML Kit, PdfBox-Android.

**Status:** v0.7.0 (ClickScan). Builds (debug + minified release), 14 unit tests pass, lint 0 errors. **Database schema is locked** (see section 2). v0.3.0 UI has not been seen on a device yet: run the section 3 checklist, starting with the v0.3.0 group.

**Main use:** notes, documents and receipts for expenses, sent by email or saved to OneDrive.

---

## Changelog

### v0.8.1: sharper text, smoother live outline, smarter focus
- Sharpening is gated (detail under 4 levels isn't boosted), so it runs ~2x stronger on text edges without speckling paper. Text on blurred test pages ~45 % darker; paper noise unchanged. Enhance (Gentle) now pushes paper to white from 246 (was 252): fewer grey blotches.
- Live camera: RGBA analysis frames, detection at 480 px (same accuracy on both test sets, ~20 % faster), corners rotated instead of the whole frame, every 80 ms (was 120). The drawn outline eases toward each detection every display frame (~70 ms time constant) instead of jumping.
- Focus: refocuses when the page shifts or the phone moves closer/further (size change > 15 %); the shutter reuses a recent focus lock only if the page hasn't moved since.
- Page editor preview decoded at 2400 px and rendered at 1800 px (was 1600 source), same as the review screen.
- `largeHeap`, and saving renders one page at a time on phones with a small heap.

### v0.8.0: sharper review, zoom, shaded boxes
- Review screen renders the page from a 2400 px photo at up to 1800 px (was ~900 px), so the preview is sharp on high-res screens.
- Pinch or double-tap to zoom on the Enhance step; the pager stops swiping while zoomed. Shared `ui/common/Zoomable.kt` (also used by the page viewer).
- DocEnhancer paper-light estimate keeps shaded boxes, banners and pictures (closing at 15 % of the page; only >~25 % darkening is treated as shadow). Shadow edges leave fainter rings.
- Tone curve eases back to linear for light greys (`Params.lift`, off for Receipt).
- Auto-detected outline pulled in 1 % toward the centre (`Quad.inset`) so no desk edge shows.
- Lab: `tools/scan-lab/fills_gen.py` + `fills_eval.py` (pages with shaded boxes under uneven light). Shaded-box error 22.9 → 10.2, paper error 2.1 → 1.5.

### v0.7.0: new enhancement and page detection
- **Enhancement rebuilt** (`imaging/DocEnhancer.kt`), used by every filter. Works in Lab: brightness divided by the paper's own brightness (even lighting, no shadows); paper tint removed (white paper under warm light); black point + gamma darken faint/thin text; coloured ink (pen, stamps, highlighter) exempt from darkening/whitening and colour-boosted; unsharp mask on brightness only; plain paper neutral. 8/16-bit only at full size (12 MP page well under 100 MB).
  Presets: Auto enhance = `AUTO`; Enhance = `GENTLE`; Grayscale = `AUTO` brightness; Receipt = `RECEIPT` (gamma 1.9, extra sharpening); Whiteboard = `WHITEBOARD`; B&W = adaptive threshold on the cleaned brightness (shadows never go black). Old per-channel `removeShadow` filters removed.
- **Page detection rebuilt** (`imaging/EdgeDetector.kt`): four views (brightness edges, colour edges, bright blob, local contrast), quads proposed from hulls and from every 4-vertex choice when the page touches another object, scored by per-side edge support (weakest side double) × size, then corners refined by fitting a line to each side (rebuilds a corner under a finger). Synthetic tests: 96 % within 2 % of true corners on an unseen set vs 57 % before.
- **Live outline:** smoothed between frames (glides instead of jittering) and kept for up to 2 missed frames.
- `tools/scan-lab/`: Python prototypes + synthetic test generator used to tune and verify both.

### v0.6.1
- **Hold a page to delete it** (document grid): long-press and release without dragging → "Delete page N?". Hold and drag still reorders. `ReorderablePageGrid(onHold)`.
- **Removed:** Stamp tool (existing stamps still show), PDF password (export field, PDF tools Add/Remove password), Expense sheet (+ `ReceiptParser`), Book split (+ `BookSplit`).
- **Lag:** background text reading (search, names) pauses while the camera is open, so preview, focus and crop/enhance stay smooth; the start-up backfill resumes where it left off.

### v0.6.0: premium features
- **Search inside scans:** library search also matches page text (OCR), with a snippet under each hit; debounced while typing. Older scans are read in the background ~10 s after start (`backfillOcr`). Background OCR now always runs (search and names need it). `DocDao.textMatches` (escaped LIKE), `ScanRepository.searchText`.
- **Expense sheet:** Library ⋮ → Expense sheet (pick a month: every receipt with a readable total dated that month) or select documents → receipt icon. CSV with Date, Merchant, Total, GST/HST, PST, Document, Pages + a TOTAL row; UTF-8 BOM for Excel; Email (default To) or Share. `util/ReceiptParser.kt` (5 tests): totals from TOTAL/AMOUNT DUE/BALANCE lines (never SUBTOTAL/TIP/CHANGE/TENDERED), GST/HST and PST/QST, GST registration numbers ignored, label-then-amount-on-next-line.
- **Single / Batch** pill above the shutter (remembered). Single: Enhance shows only Save.
- **Whiteboard** filter: glare and grey board to white, vivid marker colours.
- **Book split:** page viewer → Book split: a photo of an open book becomes two pages, cut at the fold (darkest column in the middle 24%; exact middle if none). `imaging/BookSplit.kt` (3 tests). Annotations on the spread are dropped (reported).
- **Print:** Document ⋮ → Print (Android print screen; High quality PDF without hidden text). `util/Print.kt`.
- **Long image:** Document ⋮ → Share as long image: pages stacked in one JPEG (1240 px wide, max 30 000 px tall).
- **Home-screen shortcuts:** long-press the icon → Scan / Import images (`res/xml/shortcuts.xml`, `MainActivity.ACTION_*`).

### v0.5.1
- **Automatic names** (Settings → Scanning, on by default): after a scan/import, the first page's text names the document, e.g. "Shell 2026-11-14" (first heading-like line, skipping "Welcome", addresses, phone numbers, URLs; plus a date found on the page). Only replaces made-up names ("Scan N", "Import N", "Shared N"), re-checked after OCR so a name typed meanwhile is kept. Ambiguous numeric dates pick the reading closest to today, not in the future. `util/AutoName.kt`, `ScanRepository.autoNameIfNeeded`, 8 tests in `AutoNameTest`.
- **Focus:** the camera focuses on the page's centre once the outline holds steady; the shutter refocuses first unless focus locked in the last 3 s (waits ≤ 1.5 s). Ring is white while focusing and turns **green** with a dot when the lens reports focus locked; tap-to-focus uses the same ring (larger). Auto focus waits 5 s after a manual tap.

### v0.5.0: slim OpenCV (APK 15 MB → 8.3 MB)
- `org.opencv:opencv:4.10.0` (all modules) replaced by the local **`:opencv` module**: OpenCV 4.10.0 built from source with only `core` + `imgproc` + Java bindings, for arm64-v8a, armeabi-v7a and x86_64. Native lib 21 → 6.2 MB (arm64).
- C++ runtime linked statically, so `libc++_shared.so` is gone; no other native lib needs it (checked with `readelf`).
- Every Java `native` method has its JNI symbol in the library (checked), except `StaticHelper.getLibraryList`, which is never called.
- `Utils.loadResource()` removed from the generated Java (needed `imgcodecs`, unused). Rebuild steps: `opencv/README.md`. License: `opencv/LICENSE` (Apache 2.0).

### v0.4.1: second bug and speed pass
- **Speed, export:** a stored page JPEG that already fits the export size is embedded byte-for-byte (`JPEGFactory.createFromByteArray`): no decode, no second lossy compression. High/Full quality only; Medium/Small and size-limit retries still re-encode. Typically several times faster on long documents, and sharper.
- **Bug, backup:** the database was copied while other writes (e.g. background OCR) could commit or checkpoint mid-copy. Now the copy (database + WAL) happens under the write lock, released before images are added; restore replays the WAL.
- **Bug, backup:** a page file deleted by an edit during a backup made the whole backup fail; it's now skipped.
- **Fix:** sharing one page from the viewer now respects the PDF size limit.
- Checked and fine: library query uses the `pages.documentId` index; annotation renderer is synchronised; thumbnails decode at display size; no main-thread decoding or `runBlocking` outside the one-off restore step.

### v0.4.0: ClickScan, bug and speed pass
- **Renamed to ClickScan** (launcher label, library title, share sheet, backups `ClickScan_backup_*.zip`, crash report). Package id stays `com.geodesk.scan`, so it installs over earlier versions; old backups still restore.
- **Bug:** OCR saved by copying the whole page row, so OCR finishing after an edit could put the old image back. Now `DocDao.setOcr` only writes if the page still shows the image that was read.
- **Bug:** live edge detection kept running behind the crop/enhance review, slowing both. Paused while reviewing.
- **Speed:** OpenCV loads on a background thread at start (`imaging/Cv.kt`); every OpenCV entry point waits for it.
- **Speed:** edge detection shrinks the photo before converting it (was converting the full 12 MP image); contour areas computed once.
- **Speed:** Enhance preview filters a 1100 px copy (≈2× faster); saved pages still use full resolution.
- **Speed:** saving and importing pages process two at a time (`parallelMap`), inserted in order in one transaction.
- **Speed:** text is read in the background after pages are added/edited (when Searchable is on), one page at a time, so searchable export is near-instant. Export and background OCR share a lock.
- Annotation flattening decodes straight into an editable bitmap (one fewer full-size copy).

### v0.3.3 (APK 44 MB → 15 MB)
- OCR switched to Google Play services (`play-services-mlkit-text-recognition`); model downloaded by Play at install (`com.google.mlkit.vision.DEPENDENCIES = ocr`). Same API. If the model isn't ready yet, OCR shows "still downloading" instead of failing. −12 MB.
- Excluded Bouncy Castle post-quantum tables (`org/bouncycastle/pqc/**`), unused by PDF passwords. −4 MB.
- Native libraries compressed in the APK (`useLegacyPackaging = true`); OpenCV 21 → 9 MB in the download. Installed size is a bit larger (unpacked once).
- Remaining: OpenCV ≈ 9 MB of 15. A custom OpenCV build with only core + imgproc would bring the APK to roughly 8 MB.

### v0.3.2
- **Enhance is swipeable across the whole scan session.** Swipe between every page taken so far; filter, rotate, borders (re-crop) and delete act on the page on screen; dots show position. Keep scanning returns to the camera with all pages kept. Previews are rendered at ≤ 1100 px and only one full photo is held in memory. `ShotReview.kt` (`SessionPage`, `CropState`), `CameraViewModel`.

### v0.3.1 (from first phone test)
- **Scan opens the built-in camera, manual shutter only.** Auto capture removed. ML Kit's scanner is now used only for ID cards.
- **Review after every shot:** Adjust borders (edges pre-detected; Auto / Full) → Enhance (default filter pre-applied, now labelled **Auto enhance**; rotate) → Keep scanning or Done. Pages are saved already cropped and enhanced (`ScanRepository.addEditedShots`). Back in the review = previous step / retake. `ui/camera/ShotReview.kt`.
- **Simple names:** "Scan 1", "Scan 2"… (also "Import N", "ID card N", "Merged N"); numbers never reused, Recently deleted included. `ScanRepository.defaultTitle`, `DocDao.titlesStartingWith`.
- **Library selection → Share:** one PDF per selected document with the Settings defaults (incl. size limit).
- **Page viewer:** tapping a page opens a PDF-style viewer: swipe between pages, pinch / double-tap zoom, Edit (borders + filters), Annotate, Rotate, Share this page as a PDF. `ui/viewer/PageViewerScreen.kt`.

### v0.3.0
| Area | Change | Main files |
|---|---|---|
| **Data safety** | Room schema exported to `app/schemas` and locked. `SchemaLockTest` fails if an entity changes without a version bump; `MigrationTest` (androidTest) migrates every old schema on a phone. No destructive fallback. | `AppDatabase.kt`, `test/SchemaLockTest.kt`, `androidTest/MigrationTest.kt` |
| **Backup / restore** | Settings → Backup: one zip (database, pages, signatures, settings) to OneDrive, a file or share. Restore replaces the library: unpacked to a staging folder, app restarts via `RestartActivity` (own `:restart` process), files swapped before Room opens, stored paths rewritten if the data folder changed. Zip entries are whitelisted (no path tricks). | `data/Backup.kt`, `RestartActivity.kt`, `ScanApp.kt` |
| **Crash report** | Last crash saved to `files/crash/last_crash.txt`; Settings → Help → Send crash report (email). Never sent automatically. | `util/CrashLog.kt` |
| **Camera** | Flash button cycles Off → Auto → On → Torch (hidden if no flash). Tap to focus and meter, with a ring. | `ui/camera/CameraScreen.kt` |
| **Filters** | Magic colour: black point from the 1st percentile + 25% saturation. B&W: pre-blur + median clean-up (no speckles). New **Receipt**: shadow-free grey, gamma 1.8 and a light sharpen for faded thermal print. | `imaging/ImageProcessor.kt` |
| **High detail** | Settings switch: originals at 4096 px instead of 3200. Re-edits never downscale an existing high-detail page. New **Full** export quality. | `BitmapIO.kt`, `AppSettings.kt`, `PdfExporter.kt` |
| **Size limit** | Export: None / 2 / 5 / 10 MB. Re-encodes at smaller sizes until it fits (OCR reused) and tells you the result. | `PdfExporter.exportWithinLimit`, `ScanRepository.exportPdf` |
| **Unicode text** | Hidden OCR text and watermarks use bundled DejaVu Sans (subset-embedded) whenever Helvetica can't encode the text. | `assets/fonts/`, `PdfExporter.Fonts` |
| **Email / OneDrive** | Export dialog: Email (email apps only, optional default "To" in Settings), OneDrive (OneDrive app's upload screen; falls back to the Save picker), Save, Share. | `util/Share.kt`, `ExportDialog.kt`, manifest `<queries>` |
| **Annotations** | Text, stamps and signatures turn with the page (`rot`, back-compatible JSON). Re-cropping keeps marks on the same spot of paper (homography old crop → photo → new crop). Highlighter draws at any angle, snapping within 6° of horizontal/vertical. | `imaging/Annotations.kt`, `imaging/Quad.kt` (`Homography`), `AnnotateViewModel.kt` |
| **Share queue** | Shares arriving during an import are queued, not dropped. | `ShareImportViewModel.kt` |
| **Look** | Claude-style palette: ivory paper, near-black ink, terracotta accent; serif titles; light and dark. Simpler export dialog (extras under "More options"), list-style Settings, new launcher icon. | `ui/theme/Theme.kt`, `res/values*/` |
| Fix | Crash report used an Android 9 API (would fail silently on Android 8). | `CrashLog.kt` |

Removed from the UI: `{Site}` / `{KP}` template shortcuts (still work if typed).

### v0.2.2 (first real build)
- Compiled cleanly with no code changes needed. Swapped 5 deprecated icons for their AutoMirrored versions.
- Added the Gradle wrapper (8.9), so `./gradlew` works from the command line.
- **One APK per CPU type** (`splits.abi`): arm64-v8a ≈ 44 MB release / 65 MB debug, instead of one 208 MB universal APK. Almost every phone since 2017 uses **arm64-v8a**. App Bundles are unaffected.
- **Project signing key** in `signing/` (used by debug *and* release). Any build from any machine now installs over the previous one and keeps your scans. Back up `signing/`; don't push it to a public repo. If the folder is missing, builds fall back to the normal debug key.
- Lint reviewed: StaticFieldLeak in `PdfToolsViewModel` is a false positive (application context); TrustAllX509 is inside Bouncy Castle (PdfBox encryption), not app code.

### v0.2.1 (bug review of v0.2.0)
| Pri | Bug | Fix | Files |
|---|---|---|---|
| P1 | Drag-to-reorder could swap a page and then swap it straight back (layout info is one frame stale after a swap) | Finger position tracked in screen space; swaps wait until layout catches up | `ReorderablePageGrid.kt` |
| P1 | Long-press on a page to drag also opened the page editor on release | Click suppressed for the long-press that starts a drag | `ReorderablePageGrid.kt` |
| P1 | Auto-capture re-photographed the same page every 2 s if you held still | Re-arms only after the page is removed or moves clearly; outline turns teal only when armed | `CameraScreen.kt` |
| P1 | PDFs shared from Outlook/Gmail/Teams failed to import (non-seekable stream) | Copied to a temp file first; clear error for non-PDF files | `ScanRepository.importPdf`, `FileStore.newTempFile` |
| P1 | Rotating the phone during a share-to-app import cancelled it and could leave a half-built document | Import moved to an activity-scoped `ShareImportViewModel` | `ui/share/ShareImportViewModel.kt`, `MainActivity.kt`, `AppNav.kt` |
| P1 | Auto-crop all re-cropped ML Kit/PDF/ID-card pages down to tables or boxes inside them | New `PageEntity.source`; batch auto-crop only touches raw photos and reports skipped pages | `Entities.kt`, `ScanRepository.autoCrop`, `DocumentViewModel.kt` |
| P1 | Deleting a saved signature erased it from pages using it the next time they were re-flattened | Each placement uses its own copy; unreferenced copies older than 1 day are swept at app start | `FileStore`, `ScanRepository.copySignatureForPage/pruneSignatureRefs`, `AnnotateViewModel.kt` |
| P1 | One page failing OCR made the whole searchable export fail | That page is just exported without a text layer | `ScanRepository.exportPdf` |
| P2 | Cleanup after a cancelled import was itself cancelled, leaving empty documents | `NonCancellable` cleanup | `LibraryViewModel`, `CameraScreen`, `ScanRepository.importPdf` |
| P2 | Last watermark (e.g. DRAFT) pre-filled the next export, easy to miss on a final copy | Field starts empty; last value offered as a one-tap chip | `ExportDialog.kt` |
| P2 | Annotation editor decoded signature images on the UI thread | Preloaded in the background | `Annotations.kt`, `AnnotateViewModel.kt` |

**Reviewed and fine:** annotation rotation maths, searchable text-layer placement, watermark centring, camera use-case teardown order, trash purge, folder delete, file-name template, selection state across rotation.

**Not fixed (noted):** text/stamps stay upright on page rotation; annotations don't follow big crop changes; highlighter is horizontal only; a second share arriving while one is importing is ignored.

### v0.2.0 (feature release)
| Feature | How to use | Main files |
|---|---|---|
| **Searchable PDF** | Export dialog toggle "Searchable text (OCR)", default in Settings. Invisible Helvetica text stretched over each ML Kit line box, so search and select line up with the scan. OCR is cached per page | `pdf/PdfExporter.kt` (`drawTextLayer`), `ocr/OcrEngine.kt`, `ScanRepository.ensureOcr` |
| **Drag-to-reorder** | Long-press a page and drag. Auto-scrolls at the edges. One DB write on drop. No extra library | `ui/document/ReorderablePageGrid.kt`, `ScanRepository.reorderPages` |
| **Share-to-app** | Share images or PDFs from Gallery, Outlook, Teams or Files, or "Open with" for a PDF. Images go into one new document (auto-crop + default filter); each PDF becomes its own document | `AndroidManifest.xml` intent filters, `MainActivity.handleIntent`, `AppNav.IncomingShareHandler` |
| **Batch actions** | Document menu: "Apply filter to all" and "Auto-crop all". In Select mode, both apply to the selected pages only. Shows progress | `ScanRepository.applyFilter/autoCrop`, `BatchDialogs.kt` |
| **Signature & stamp** | Annotate → Sign: draw once, saved as a transparent PNG and reusable. Stamp: presets (APPROVED, REVIEWED, FIELD COPY…), custom text, optional date, colour | `ui/annotate/AnnotateDialogs.kt` |
| **Annotations** | Pen, Highlighter (snaps straight), Arrow, Text, Stamp, Sign, Move (drag, resize, delete), Undo, Clear. Open from the page editor (pen icon) or Select mode → Annotate | `imaging/Annotations.kt`, `ui/annotate/*` |
| **File name template** | Settings → e.g. `{Site}_{KP}_{date}`. Built-ins: `{title} {folder} {date} {time} {pages}`. Any other `{Key}` comes from a tag `Key:Value` | `util/FileNameTemplate.kt`, `AppSettings.kt`, `SettingsScreen.kt` |
| **Folders & tags** | Folder chips on the library (long-press: rename/delete). Move docs via selection or document menu. New docs land in the folder you're viewing. Tags per document; library search matches title or tags | `FolderEntity`, `LibraryScreen.kt`, `DocumentScreen.kt` |
| **ID card mode** | Library bar or Add page → ID card. ML Kit captures 2 pages (falls back to picking 2 photos without Play services). Front and back placed at true size (85.6 mm) on one A4 page | `imaging/IdCardComposer.kt`, `ScanRepository.addIdCard` |
| **Watermark** | Export dialog field. Diagonal, 18% opacity, sized to the page. Last value remembered | `PdfExporter.drawWatermark` |
| **Recently deleted** | Deleting a document moves it to the bin (menu → Recently deleted). Restore, delete forever or empty. Auto-purged after 30 days at app start | `TrashScreen.kt`, `DocDao.setDeleted`, `ScanRepository.purgeTrash` |
| **Built-in camera** | Camera button. CameraX preview + OpenCV outline on a 640×480 analysis stream (~8 fps), turns teal when steady, **auto-captures** after about 1 s still (toggle). Multi-page, then Done. Works without Google Play services | `ui/camera/CameraScreen.kt` |
| **Settings** | Default photo filter, page size, quality, searchable on/off, file name template | `ui/settings/SettingsScreen.kt` |

Also new: thumbnails show a pen badge when a page has annotations; the editor shows "Annotations are kept" when re-cropping an annotated page.

### v0.1.1 (bug-fix pass, all kept)
Duplicate-native-lib `pickFirsts`, R8 rules, visible rotate (Adjust tab), discard prompt, preview matches the saved filter, unique export folders, reorder without dialog, selection survives rotation, Save to device survives process death.

---

## 1. First build

1. Open `GeoDeskScan` in Android Studio (Koala 2024.1.1+), JDK 17 or 21.
2. Sync, then Run. CLI: `./gradlew :app:assembleRelease` → `app/build/outputs/apk/release/app-arm64-v8a-release.apk`.
3. Building on a machine with ≤ 8 GB RAM: add `--max-workers=1` (R8 is memory hungry).
4. `./gradlew :app:testDebugUnitTest` runs the logic tests (page ranges, file name template, quad geometry).
5. Run on a **real phone**. ML Kit scanning needs Play services; the built-in Camera, Gallery, PDF import and share-to-app work everywhere.

### Compile notes (all resolved in v0.2.2, kept for reference)
| Area | What to check |
|---|---|
| Icons | `RotateRight`, `Label`, `DriveFileMove`, `Undo` may be deprecated in favour of AutoMirrored versions (warnings). Swap if Studio suggests it. |
| PdfBox-Android | `PDType1Font.HELVETICA(_BOLD)`, `RenderingMode.NEITHER`, `Matrix(a,b,c,d,e,f)`, `Matrix.getRotateInstance`, `Matrix.translate`, `setNonStrokingColor(r,g,b)`, `JPEGFactory.createFromImage(doc, Bitmap, Float)`. Adjust if signatures differ. |
| CameraX 1.3.4 | `ResolutionSelector`, `ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER`, `ImageProxy.toBitmap()`. |
| Lifecycle | `androidx.lifecycle.compose.LocalLifecycleOwner` (lifecycle 2.8+). Older: `androidx.compose.ui.platform.LocalLifecycleOwner`. |
| Compose | `Modifier.animateItem()` needs foundation 1.7+ (BOM 2024.09+). `TabRow` may warn as deprecated. |
| ML Kit scanner | Still beta. Check for a newer version. |

---

## 2. Architecture

```
com.geodesk.scan
├── ScanApp.kt              OpenCV, PdfBox, repository; prunes exports + purges trash at start
├── MainActivity.kt         Compose host; receives shared files (SEND / SEND_MULTIPLE / VIEW)
├── data/                   Entities (Folder, Document, Page), DocDao, AppDatabase, FileStore,
│                           AppSettings (SharedPreferences), ScanRepository (all business logic)
├── imaging/                Quad, BitmapIO, EdgeDetector, ImageProcessor, IdCardComposer,
│                           Annotations (model, JSON, transforms) + AnnotationRenderer
├── pdf/                    PdfExporter (images, text layer, watermark, password), PdfTools
├── ocr/OcrEngine.kt        ML Kit text + normalized line boxes
├── util/                   PageRanges, FileNameTemplate, Share
└── ui/                     AppNav (+ share handler), common/, library/, trash/, document/
                            (ReorderablePageGrid, BatchDialogs, ExportDialog), edit/, annotate/,
                            camera/, ocr/, tools/, settings/, theme/
```

### Page image pipeline
```
originalPath ──(corners + filter + rotation)──► processedPath ──(+ annotations)──► finalPath
                                                                                     │
                     outputPath = finalPath ?: processedPath  ◄──────────────────────┘
                     (thumbnails, share, export, OCR all use outputPath)
```

**Design rules (keep these):**
- `originalPath` is never modified. Every derived image gets a **new unique filename**; the old one is deleted (no stale Coil thumbnails).
- Annotations are stored as JSON, normalized to the page (sizes relative to page width) and **flattened into `finalPath`**. Re-cropping or filtering re-flattens them; rotating rotates them too.
- `AnnotationRenderer` is the only drawing code, used by both the editor (via `nativeCanvas`) and the flatten step, so what you see is what's saved.
- Any change to a page's output clears `ocrText` and `ocrLines`.
- Every export goes to its own folder (`FileStore.newExportDir`). Never clear the exports folder wholesale.
- Anything waiting on a system picker keeps a **path** in saved state, never an in-memory lambda.
- Deleting a document = soft delete (`deletedAt`). Only `deleteForever` removes files.
- Room schema is **locked**. To change an entity: bump `AppDatabase.VERSION`, add a `Migration` to `MIGRATIONS`, build, freeze the new hash in `SchemaLockTest`, run `MigrationTest` on a phone.
- Backup zip format is versioned (`format: 1` in `manifest.json`). A backup from a newer schema is refused.
- The app declares CAMERA for the CameraX screen; it no longer uses the system camera intent.

---

## 3. Manual test checklist

**v0.7.0 (test first)**
- [ ] Auto enhance on a page under warm room light with a hand shadow: paper pure white, no yellow, no shadow; text black and crisp; red/blue ink and highlighter keep their colour.
- [ ] Receipt filter on a faded receipt: dark readable print. B&W: no black blotches where the shadow was.
- [ ] Detection: white paper on a white/light-grey table, page on a dark desk, page touching a keyboard or another sheet, a finger over one edge: outline on the page each time; outline steady while holding still.
- [ ] Re-edit an old page's filter: new look applies.

**v0.6.1**
- [ ] Document: hold a page and let go → delete prompt. Hold and drag → reorders, no prompt.
- [ ] Annotate has no Stamp; Export and PDF tools have no password options; no Expense sheet; viewer has no Book split.
- [ ] Open the camera right after launching the app: preview smooth.

**v0.6.0**
- [ ] Search a word that is only inside a scan (not the title): document listed with a snippet. Older scans found after a minute.
- [ ] Scan 3 receipts → Library ⋮ → Expense sheet → this month → Email: CSV opens in Excel with right totals and GST; TOTAL row sums.
- [ ] Single mode: one shot → Save → document opens. Batch remembered after restart.
- [ ] Whiteboard filter on a whiteboard photo. Book split on an open book: two pages, cut at the fold.
- [ ] Print → printer list / Save as PDF. Share as long image → one tall picture.
- [ ] Long-press the app icon → Scan opens the camera; Import images opens the picker.

**v0.5.1**
- [ ] Hold the phone over a page: small ring on the page, turns green. Tap elsewhere: big ring there, turns green. Shoot: photo sharp.
- [ ] Scan a receipt with Automatic names on → after a few seconds the library shows e.g. "Shell 2026-11-14". Rename a scan yourself right away → your name stays. Switch off → "Scan N" stays.

**v0.5.0**
- [ ] Launch, scan a page: live outline, Auto borders, every filter (Auto enhance, Enhance, Grayscale, B&W, Receipt) render.
- [ ] Import from gallery (auto-crop), batch filter, ID card, annotate + re-crop. Any crash → Settings → Send crash report.

**v0.4.1**
- [ ] Export a 10-page document at High quality: quicker than v0.4.0; zoom in, pages as sharp as in the app.
- [ ] Export at Medium and with a 2 MB limit: still shrinks.
- [ ] Back up while text is being read in the background (right after a scan), then restore: everything there.

**v0.4.0**
- [ ] App shows as ClickScan; installs over v0.3.3 with library intact.
- [ ] Cold start feels quick; first scan right after launch still detects edges.
- [ ] Scan 5 pages, Done: saving is noticeably faster than v0.3.3.
- [ ] Wait ~10 s, then export searchable PDF: "Reading text" steps are skipped or instant.
- [ ] Edit a page's filter immediately after scanning, then export: the edited version is in the PDF.

**v0.3.3**
- [ ] Install over v0.3.2: library intact. Run OCR (Extract text) on a page and export a searchable PDF: text found.
- [ ] Protect / unlock a PDF in PDF tools still works.

**v0.3.2**
- [ ] Scan 3 pages with Keep scanning. On Enhance, swipe back to page 1, change its filter, rotate it, fix its borders (Crop icon → Apply). Swipe to page 3 and delete it. Done → document has 2 pages matching what you saw.
- [ ] Back on Enhance returns to the camera with pages kept; Back on a fresh shot's borders = Retake.

**v0.3.1**
- [ ] Scan: no auto capture. Shoot → corners on the page → drag one → Next → Auto enhance applied → Keep scanning → second page → Done. Document shows both pages cropped.
- [ ] Review: Back on Enhance returns to borders; Back on borders = retake (photo discarded).
- [ ] New documents are named Scan 1, Scan 2…
- [ ] Library: select 2 documents → Share → 2 PDFs in the share sheet.
- [ ] Tap a page → swipe left/right through pages; pinch and double-tap zoom; when zoomed, swipe pans instead of turning. Edit / Annotate / Rotate / Share act on the page on screen and the viewer updates.

**v0.3.0**
- [ ] Look: library, document, export dialog and settings in light and dark mode. Nothing unreadable, accent on primary buttons only.
- [ ] Camera: flash cycles Off/Auto/On/Torch and the photo matches. Tap the preview: ring appears, focus shifts.
- [ ] Filters on a crumpled receipt: Magic colour, B&W (no speckles), Receipt (faint print darker, still grey).
- [ ] High detail on: new scan, zoom on small print. Export with Full quality.
- [ ] Export 5 MB limit on a 15-page document → message says it shrank, file is under 5 MB.
- [ ] Email: only email apps offered, PDF attached, subject = file name, default "To" filled.
- [ ] OneDrive: upload screen opens. Uninstall/disable OneDrive → Save picker opens instead.
- [ ] Searchable PDF with "Café Zürich – 1 200 €": search finds it.
- [ ] Annotate a stamp + text, rotate page 90° → they turn with the page. Re-crop tighter → marks stay on the same words.
- [ ] Highlighter at 30° draws slanted; near-horizontal snaps flat.
- [ ] Backup to OneDrive / Save. Delete a document, Restore → app restarts, document back, thumbnails and signatures intact.
- [ ] Restore a non-zip file → clear error, library untouched.
- [ ] Share 3 photos, then immediately share a PDF → both imported.
- [ ] Settings → Help shows no crash; after a crash, Send crash report opens email with the file.

**Capture**
- [ ] ML Kit Scan 3 pages → document with 3 pages.
- [ ] Built-in Camera: grant permission; outline follows a page, turns teal when steady and auto-captures. Toggle auto off and use the shutter. Take 3, Done → document. Take 1 → editor opens.
- [ ] Camera back button with pages taken → Keep / Discard prompt.
- [ ] ID card from the library: capture front and back → one A4 page with both cards. Repeat without Play services (emulator) → picks 2 photos.
- [ ] Share 3 photos from Gallery to the app → new document. Share a PDF from Outlook/Files → imported. "Open with" a PDF works. Share while the app is already open.

**Editing**
- [ ] Borders: drag corners (loupe) and edges, crossed corners turn red and block Save.
- [ ] Adjust: filters, Rotate shows in the preview. Back with changes → Discard prompt.
- [ ] Long-press drag a page to a new spot, including dragging to the bottom of a long document (auto-scroll). Order persists after leaving and returning.
- [ ] Apply filter to all (B&W) and Auto-crop all, then the same on 2 selected pages only.

**Annotate**
- [ ] Pen, highlighter (straight line), arrow, text, stamp with date, new signature, reuse a saved signature.
- [ ] Move tool: drag, + / −, delete. Undo several steps. Clear all then Undo.
- [ ] Save → thumbnail shows annotations and a pen badge. Re-open → still editable.
- [ ] Re-crop and rotate an annotated page → annotations kept and rotated with it.

**Export**
- [ ] Searchable on: open the PDF in a viewer, search a word that's on the page, and check the highlight lands on the word. Select and copy text.
- [ ] Watermark "DRAFT" appears diagonally and faint. Password prompt works.
- [ ] Settings template `{Site}_{KP}_{date}`, document tags `Site:Cheecham, KP:12+300` → export name `Cheecham_12+300_2026-…`.

**Organize**
- [ ] Create a folder, move 2 docs in, filter by it. A new scan while viewing the folder lands in it. Rename and delete the folder (docs kept, unfiled).
- [ ] Tags show in the library; searching a tag finds the doc.
- [ ] Delete a document → it's in Recently deleted with days left. Restore it. Delete forever. Empty.

**Regression (from v0.1.x)**
- [ ] Merge, split, extract, OCR screen, PDF tools, Save to device with "Don't keep activities" on, selection survives rotation, release (minified) build runs export + OCR.

---

## 4. Known limitations / next ideas
- OCR is ML Kit Latin script only; DejaVu covers Latin, Greek and Cyrillic in the text layer.
- Restore replaces the library (no merge).
- Not done on purpose: GPS / timestamp stamps and field report templates (not needed for notes and receipts).

---

## 5. Version notes
AGP 8.5.2, Gradle 8.9, Kotlin 2.0.20, KSP 2.0.20-1.0.25, Compose BOM 2024.09.02, Room 2.6.1, Navigation 2.8.1, Lifecycle 2.8.6, CameraX 1.3.4, Coil 2.7.0, OpenCV 4.10.0, PdfBox-Android 2.0.27.0, ML Kit text-recognition 16.0.1, document-scanner 16.0.0-beta1, JUnit 4.13.2. compileSdk/targetSdk 34, minSdk 26.
Bump `compileSdk`/`targetSdk` to the Play Store's current required level before publishing. Upgrade AGP and Kotlin together and keep KSP matched to Kotlin. OpenCV adds roughly 10 to 15 MB per ABI, so publish as an App Bundle.

---

## 6. Prompt to give Claude

> I'm attaching an Android Studio project, GeoDeskScan v0.2.1 (Kotlin, Compose, Room, CameraX, OpenCV, ML Kit, PdfBox-Android). It's a CamScanner-style scanner. Read HANDOFF.md first. The code has never been compiled.
> Step 1: Help me get it to compile and run. I'll paste build errors one batch at a time. Fix them with minimal changes that keep the design rules in section 2. Give me full replacement files.
> Step 2: Run the unit tests, then go through the section 3 checklist with me one group at a time and fix bugs.
> Step 3: Only after that, look at section 4 for improvements.
