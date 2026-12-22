"""Builds pack SQLite files from Room's exported schema JSON (docs/diet-plan.md §6.2, §8.1 step 5).

The tables, indices, FTS table and its content-sync triggers are created with Room's own `createSql`, and
`room_master_table` and `PRAGMA user_version` are written as Room would, so Room opens the file in place
without writing to it. `android_metadata` is created up front so Android's open helper only updates it in
place. The FTS4 index is rebuilt from the content table, then the file is VACUUMed. Gzip output carries no
timestamp or name, so the same input gives the same bytes.
"""
import gzip
import hashlib
import json
import os
import shutil
import sqlite3


def load_schema(path):
    with open(path, encoding="utf-8") as f:
        db = json.load(f)["database"]
    return db


def columns(schema, table):
    for e in schema["entities"]:
        if e["tableName"] == table:
            return [(f["columnName"], f.get("notNull", False)) for f in e["fields"]]
    raise KeyError(table)


def create(conn, schema):
    for e in schema["entities"]:
        t = e["tableName"]
        conn.execute(e["createSql"].replace("${TABLE_NAME}", t))
        for idx in e.get("indices", []):
            conn.execute(idx["createSql"].replace("${TABLE_NAME}", t))
    for e in schema["entities"]:
        for trig in e.get("contentSyncTriggers", []):
            conn.execute(trig)
    for v in schema.get("views", []):
        conn.execute(v["createSql"].replace("${VIEW_NAME}", v["viewName"]))
    for q in schema.get("setupQueries", []):
        conn.execute(q)
    conn.execute("CREATE TABLE IF NOT EXISTS android_metadata (locale TEXT)")
    conn.execute("INSERT INTO android_metadata VALUES ('en_US')")
    conn.execute(f"PRAGMA user_version = {int(schema['version'])}")


def insert(conn, schema, table, rows):
    cols = columns(schema, table)
    names = [c for c, _ in cols]
    sql = f"INSERT INTO `{table}` ({', '.join('`%s`' % n for n in names)}) VALUES ({', '.join('?' for _ in names)})"
    for r in rows:
        for c, not_null in cols:
            if not_null and r.get(c) is None:
                raise ValueError(f"{table}.{c} is NOT NULL but missing in {r.get('id') or r.get('code')}")
        conn.execute(sql, [r.get(n) for n in names])


def build(path, schema_path, tables, fts=None):
    """tables: [(table, rows)] in insert order; fts: FTS table to rebuild from its content table."""
    schema = load_schema(schema_path)
    if os.path.exists(path):
        os.remove(path)
    conn = sqlite3.connect(path)
    try:
        return _build(conn, path, schema, tables, fts)
    finally:
        conn.close()


def _build(conn, path, schema, tables, fts):
    conn.execute("PRAGMA journal_mode = DELETE")
    conn.execute("PRAGMA page_size = 4096")
    with conn:
        create(conn, schema)
        for table, rows in tables:
            insert(conn, schema, table, rows)
    # VACUUM may renumber the rowids of tables without an INTEGER PRIMARY KEY (food has a TEXT key), and the
    # external-content FTS index is keyed by those rowids, so the index is rebuilt after it and then checked.
    conn.execute("VACUUM")
    if fts:
        content = next(e["ftsOptions"]["contentTable"] for e in schema["entities"] if e["tableName"] == fts)
        cols = [f["columnName"] for e in schema["entities"] if e["tableName"] == fts for f in e["fields"]]
        with conn:
            conn.execute(f"INSERT INTO `{fts}`(`{fts}`) VALUES ('rebuild')")
            conn.execute(f"INSERT INTO `{fts}`(`{fts}`) VALUES ('optimize')")
        bad = conn.execute(
            f"SELECT COUNT(*) FROM `{content}` c LEFT JOIN `{fts}` t ON t.rowid = c.rowid WHERE t.rowid IS NULL OR t.`{cols[0]}` IS NOT c.`{cols[0]}`"
        ).fetchone()[0]
        n_fts = conn.execute(f"SELECT COUNT(*) FROM `{fts}`").fetchone()[0]
        n_content = conn.execute(f"SELECT COUNT(*) FROM `{content}`").fetchone()[0]
        if bad or n_fts != n_content:
            raise SystemExit(f"{path}: FTS index out of step with {content} ({bad} bad, {n_fts} vs {n_content})")
    ok = conn.execute("PRAGMA quick_check").fetchone()[0]
    if ok != "ok":
        raise SystemExit(f"{path}: quick_check {ok}")
    return schema["identityHash"], int(schema["version"])


def gzip_file(src, dst):
    with open(src, "rb") as fi, open(dst, "wb") as fo:
        with gzip.GzipFile(filename="", mode="wb", compresslevel=9, fileobj=fo, mtime=0) as gz:
            shutil.copyfileobj(fi, gz, 1 << 20)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()
