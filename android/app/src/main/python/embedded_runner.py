"""Start the bundled DIABLO GLORY backend from the app's writable private directory."""
import asyncio
import os
import sys
import traceback

def run(backend_dir):
    os.makedirs(backend_dir, exist_ok=True)
    os.environ["HOME"] = backend_dir
    os.chdir(backend_dir)
    if backend_dir not in sys.path:
        sys.path.insert(0, backend_dir)

    try:
        import app as diablo_backend
        asyncio.run(diablo_backend.main())
    except BaseException:
        traceback.print_exc()
        raise
