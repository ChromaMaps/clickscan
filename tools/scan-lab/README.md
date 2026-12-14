# Scan lab: measure page detection and enhancement off-device

Python prototypes of `EdgeDetector.kt` and `DocEnhancer.kt`, plus a synthetic test set with
known page corners (warm light, shadows, fingers, clutter, white-on-white, blur, JPEG).

```
pip install opencv-python-headless numpy pillow
python3 gen.py set 60                # 60 test photos + meta.json (SEED=99 for a different set)
python3 detect.py set                # old vs new detector: share within 2 % / 3 % of true corners
python3 enhance.py set 4,6,9 out.jpg # original | old Auto enhance | new, side by side
python3 intver.py                    # integer (app) version vs float reference: mean diff
```

`intver.py` mirrors the Kotlin `DocEnhancer` operation for operation (8-bit/16-bit, saturating
like `Mat.convertTo`). Change both together.

Results at v0.7.0 (unseen set, SEED=99, 80 photos): new detector 96 % within 2 % (old 57 %);
integer enhancer within 1 level of the float reference.
