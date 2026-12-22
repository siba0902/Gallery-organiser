#!/usr/bin/env bash
# Downloads the two face models (OpenCV Zoo) and checks that they are exactly the expected files
set -e
cd "$(dirname "$0")/app/src/main/assets"
B=https://github.com/opencv/opencv_zoo/raw/48b10fa505aeb51fbd127fc60a5c660040e823b7/models
[ -f face_det.onnx ] || curl -fsSL --retry 4 -o face_det.onnx $B/face_detection_yunet/face_detection_yunet_2023mar.onnx
[ -f face_rec.onnx ] || curl -fsSL --retry 4 -o face_rec.onnx $B/face_recognition_sface/face_recognition_sface_2021dec.onnx
sha256sum -c <<S
8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4  face_det.onnx
0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79  face_rec.onnx
S
