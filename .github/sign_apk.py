import base64
import json
import os
import subprocess
import tempfile
from pathlib import Path

config = json.loads(os.environ.pop("SIGNING"))
with tempfile.TemporaryDirectory() as directory:
    store = Path(directory) / "release.p12"
    store.write_bytes(base64.b64decode(config["store"], validate=True))
    signer = Path(os.environ["ANDROID_HOME"]) / "build-tools/34.0.0/apksigner"
    subprocess.run([str(signer), "sign", "--ks", str(store), "--ks-key-alias",
                    config["alias"], "--ks-pass", "env:STORE_PASS", "--out",
                    "ConneX-Android.apk", "android/app/build/outputs/apk/prototype/app-prototype.apk"],
                   env={**os.environ, "STORE_PASS": config["password"]}, check=True)
