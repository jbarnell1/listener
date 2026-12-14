"""Run from the ListenerASR Python venv on Windows, with no external model access."""
import os
import sys
from pathlib import Path

root = Path(__file__).resolve().parent
bins = [Path(sys.prefix) / "Lib" / "site-packages" / "nvidia" / lib / "bin"
        for lib in ("cuda_runtime", "cublas", "cudnn")]
handles = [os.add_dll_directory(str(d)) for d in bins]
os.environ["PATH"] = os.pathsep.join([*map(str, bins), os.environ["PATH"]])
os.environ["HF_HUB_OFFLINE"] = "1"
os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
os.environ.setdefault("ASR_MODEL_DIR", str(root / "small.en"))
os.environ["ASR_TOKEN_FILE"] = str(root / "asr.key")

if __name__ == "__main__":
    if sys.argv[1:] == ["--test"]:
        import subprocess
        import time
        from asr_node import recognize
        sample = (root / "test.wav").read_bytes()
        for run in range(3):
            start = time.monotonic()
            output = recognize(sample)
            print(run, round(time.monotonic()-start, 2), "sec", len(output["words"]), "words")
            subprocess.run(["nvidia-smi", "--query-gpu=memory.used,memory.free",
                            "--format=csv,noheader"], check=True)
    elif not sys.argv[1:]:
        import uvicorn
        from asr_node import app
        if not (root / "asr.key").is_file():
            sys.exit("Missing local authorization file")
        uvicorn.run(app, host="127.0.0.1", port=18765, access_log=False,
                    proxy_headers=False, log_config=None)
    else:
        sys.exit("Use --test to run the synthetic benchmark")
