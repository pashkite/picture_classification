#!/usr/bin/env bash
# Downloads the MobileCLIP-S0 ONNX files into models/ (not committed).
# The app packages models/assets/; the prompt script also uses the text model.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO="https://huggingface.co/Xenova/mobileclip_s0/resolve/main"
mkdir -p models/assets models/text

fetch() { # url dest
  if [ ! -s "$2" ]; then
    echo "downloading $2"
    curl -fL --retry 4 -o "$2.part" "$1" && mv "$2.part" "$2"
  fi
}

fetch "$REPO/onnx/vision_model.onnx" models/assets/mobileclip_s0_vision.onnx
if [ "${1:-}" = "--with-text" ]; then
  fetch "$REPO/onnx/text_model.onnx" models/text/text_model.onnx
  fetch "$REPO/tokenizer.json" models/text/tokenizer.json
fi
