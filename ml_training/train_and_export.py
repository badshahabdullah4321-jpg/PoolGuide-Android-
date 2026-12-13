"""
Train a Table-Color-Invariant YOLO Detector for PoolGuide and export to TFLite.
Run on free Google Colab or Kaggle GPU:
  pip install ultralytics
  python train_and_export.py
"""
from ultralytics import YOLO

def main():
    model = YOLO("yolo11n.pt")

    model.train(
        data="poolguide_dataset.yaml",
        epochs=80,
        imgsz=640,
        batch=16,
        hsv_h=0.5,
        hsv_s=0.6,
        hsv_v=0.4,
        fliplr=0.5,
        flipud=0.5,
        degrees=5.0,
        scale=0.25,
        project="runs/poolguide",
        name="color_agnostic_v1"
    )

    model.export(format="tflite", half=True, imgsz=640)

if __name__ == "__main__":
    main()
