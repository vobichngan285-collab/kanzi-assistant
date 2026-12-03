# v0.0.4 implementation scope and acceptance

## Branch isolation
- Parent: `exp/bluestar-smart-finder-yoloe-v003-multicandidate-20261203`
- Parent commit at branch creation: `b672979a3aa581d802833428919cd17e8bdd8d61`
- New branch: `exp/bluestar-smart-finder-yoloe-v004-ocr-arbitration-20261203`
- Independent Android package: `com.vobich.bluestar.yoloelab.v004`
- No writes to formal BlueStar app, OpenOCR frozen baseline, v0.0.2 or v0.0.3.

## Confirmed functional scope
1. Keep official YOLOE-26n-seg-pf checkpoint and raw one-to-many export; no weight changes.
2. Remove the per-anchor five-class truncation. Collect all classes >= 0.30 up to the emergency 20,000-candidate guard.
3. Keep same-class NMS (IoU 0.70).
4. Replace transitive connected-component grouping with greedy seed-based grouping (IoU >= 0.50).
5. Separate large edge-touching scene/context hypotheses from object ROIs.
6. Keep at most five unique primary categories per object. Keep the remaining post-NMS hypotheses internally as OCR-only reserve; do not voice them.
7. Run frozen OpenOCR v0.1.11 DB detector once on the full source image at long side 1600.
8. Run frozen RepSVTR recognizer once over the ordered text boxes using the baseline's dynamic batch behavior.
9. Assign recognized text boxes to object ROIs by spatial containment/overlap.
10. Apply deterministic offline alias matching; never force a label when OCR evidence is weak, missing or conflicting.
11. Speak up to five object decisions using Android system Chinese TTS.
12. Export detailed JSON with primary candidates, OCR reserve candidates, scene context, OCR text boxes, confidence scores, timings and arbitration state.

## Frozen OCR provenance
- Source branch: `baseline/openocr-meanfix-v0111-20261128`
- Source implementation: `DbLocator.kt`, `TextLocator.kt`, `OfficialGeometry.kt`, `DbResolution.kt`, and the official preparation/CTC decode path from `Reader.kt`
- Asset source release: `bluestar-openocr-text-canvas-v030-20261130`
- Assets: `repvit-db.onnx`, `rep.onnx`, `chars.txt`
- Build verifies each extracted asset against the frozen APK's `frozen-binary-verification.json`, `openocr-report.json` and `db-asset.sha256`.
- OpenOCR model weights and dictionary are not modified.
- MNN/OpenCL cooperative OCR execution is intentionally not imported into this first YOLOE+OCR integration; OCR runs through ONNX Runtime CPU.

## Automated checks
- Candidate grouping unit tests: same-anchor multi-class grouping, Top-5 plus OCR reserve, scene-context separation, non-transitive seed grouping.
- Arbitration unit tests: Coca-Cola OCR alias can promote Coke from the reserve; weak OCR cannot force a class.
- Android release build, APK signature, package/version, camera-only permission, no INTERNET permission, required model assets and native libraries.
- SHA256 verification of YOLOE and frozen OpenOCR assets.

## Device acceptance still required
Use the same 3072 x 4096 Coke bottle reference image on vivo X200 Pro:
- Verify OCR actually reads bottle label text and assigns it to the bottle ROI.
- Verify Coke can be promoted from the reserve only when OCR text supports it.
- Verify ruler and laptop are separate object groups and scene/background hypotheses are not treated as physical objects.
- Check OCR false positives, ambiguous/missing text behavior, TTS wording, PSS/memory, cold and warm latency.
- Compare full pipeline latency against v0.0.3's 429 ms ONNX + 786 ms postprocess observation; this is a reference, not a pass/fail target.
- Do not change frozen baselines based solely on CI success.

## Known experimental rules, not yet calibrated
- Low/high YOLOE thresholds: 0.30/0.60.
- Object grouping IoU: 0.50.
- Scene-context heuristic: large area plus image-edge contact.
- OCR line mean confidence gate: 0.50.
- Initial aliases are intentionally small and should be expanded only with verified examples.
