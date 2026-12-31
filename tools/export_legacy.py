"""Export a debuggable JingYue v1 shelf without uninstalling or changing it."""
import argparse
import json
from pathlib import Path
import shutil
import sqlite3
import subprocess
import tarfile
import tempfile
import zipfile

PACKAGE = "com.local.htmlreader"


def convert(source, destination):
    with tempfile.TemporaryDirectory() as tmp, tarfile.open(source) as tar:
        files = {m.name: m for m in tar if m.isfile()}
        if "databases/library.db" in files:
            db = Path(tmp, "library.db")
            for suffix in ("", "-wal", "-shm", "-journal"):
                item = files.get("databases/library.db" + suffix)
                if item:
                    with tar.extractfile(item) as data, Path(str(db) + suffix).open("wb") as out:
                        shutil.copyfileobj(data, out)
            connection = sqlite3.connect(db)
            try:
                connection.execute("pragma trusted_schema=off")
                books = [dict(json.loads(meta), scrollProgress=ratio)
                         for meta, ratio in connection.execute("select metadata, progress from docs")]
            finally:
                connection.close()
        elif "files/library_index.json" in files:
            books = json.load(tar.extractfile(files["files/library_index.json"]))
        else:
            raise ValueError("没有找到旧版书架，请保留旧应用")
        if not books or len(books) > 10000:
            raise ValueError("旧版书架为空或超过一万篇")
        items = [files["files/library/" + book["sandboxRelPath"]] for book in books]
        if sum(x.size for x in items) > 4 * 1024**3 or any(x.size > 512 * 1024**2 for x in items):
            raise ValueError("书架超过恢复容量，请保留旧应用")
        for book in books:
            book.pop("sourceUri", None)
        metadata = json.dumps(books, ensure_ascii=False).encode()
        if len(metadata) > 8 * 1024**2:
            raise ValueError("书架索引过大")
        with zipfile.ZipFile(destination, "x", zipfile.ZIP_DEFLATED) as output:
            output.writestr("jingyue-v1.json", metadata)
            for i, item in enumerate(items):
                with tar.extractfile(item) as data, output.open(f"books/{i}.html", "w") as out:
                    shutil.copyfileobj(data, out)
        with zipfile.ZipFile(destination) as check:
            if check.testzip() is not None:
                raise ValueError("备份校验失败，切勿卸载旧版")
        print(f"已校验 {len(books)} 篇文档，备份位于 {destination}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--output", type=Path, default=Path("jingyue-backup.zip"))
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp:
        source = Path(tmp, "shelf.tar")
        subprocess.run([args.adb, "shell", "am", "force-stop", PACKAGE], check=True)
        with source.open("wb") as out:
            subprocess.run([args.adb, "exec-out", "run-as", PACKAGE, "tar", "-cf", "-",
                            "files", "databases"], check=True, stdout=out)
        convert(source, args.output)
