"""Reference MobileCLIP-S0 pipeline in Python, matching the Hugging Face
preprocessor config (shortest edge 256, bilinear, center crop 256, /255,
no normalization). Used to build prompt embeddings and test fixtures."""
import json
import pathlib

import numpy as np
import onnxruntime as ort
from PIL import Image
from tokenizers import Tokenizer

ROOT = pathlib.Path(__file__).resolve().parent.parent
MODELS = ROOT / "models"
SIZE = 256
MAX_TOKENS = 77


def preprocess(img: Image.Image) -> np.ndarray:
    img = img.convert("RGB")
    w, h = img.size
    # Same rule as transformers' get_resize_output_image_size (shortest_edge).
    if w <= h:
        nw, nh = SIZE, int(SIZE * h / w)
    else:
        nw, nh = int(SIZE * w / h), SIZE
    img = img.resize((nw, nh), Image.BILINEAR)
    left, top = (nw - SIZE) // 2, (nh - SIZE) // 2
    img = img.crop((left, top, left + SIZE, top + SIZE))
    x = np.asarray(img, dtype=np.float32) / 255.0
    return x.transpose(2, 0, 1)[None]


def normalize(v: np.ndarray) -> np.ndarray:
    return v / np.linalg.norm(v, axis=-1, keepdims=True)


class Clip:
    def __init__(self, with_text: bool = True):
        self.vision = ort.InferenceSession(str(MODELS / "assets/mobileclip_s0_vision.onnx"))
        if with_text:
            self.text = ort.InferenceSession(str(MODELS / "text/text_model.onnx"))
            self.tok = Tokenizer.from_file(str(MODELS / "text/tokenizer.json"))
            self.tok.enable_truncation(MAX_TOKENS)
            self.tok.enable_padding(length=MAX_TOKENS, pad_id=0, pad_token="!")

    def image(self, img: Image.Image) -> np.ndarray:
        return normalize(self.vision.run(None, {"pixel_values": preprocess(img)})[0])[0]

    def texts(self, texts: list[str]) -> np.ndarray:
        ids = np.array([e.ids for e in self.tok.encode_batch(texts)], dtype=np.int64)
        return normalize(self.text.run(None, {"input_ids": ids})[0])
