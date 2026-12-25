#!/bin/sh
set -eu
cd "${MODEL_DIR:-models}"
fetch() {
  file=$1
  digest=$2
  url=$3
  if [ -f "$file" ] && echo "$digest  $file" | sha256sum -c -; then return; fi
  curl -fsSL --retry 3 "$url" -o "$file.part"
  echo "$digest  $file.part" | sha256sum -c -
  mv "$file.part" "$file"
}
root=https://huggingface.co/onnx-community/Qwen3-Embedding-0.6B-ONNX/resolve/c25a394dd583836952667c12f008335071b3f43d
fetch model.onnx 87cd124e0ef1fd1f223ebc283efccbaeac386d0b08344701c46975d0657b591f "$root/onnx/model_quantized.onnx"
fetch tokenizer.json def76fb086971c7867b829c23a26261e38d9d74e02139253b38aeb9df8b4b50a "$root/tokenizer.json"
fetch generator.json c0382117ea329cdf097041132f6d735924b697924d6f6fc3945713e96ce87539 https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct/resolve/989aa7980e4cf806f80c7fef2b1adb7bc71aa306/tokenizer.json
