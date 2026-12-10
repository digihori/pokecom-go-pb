#!/usr/bin/env python3
"""PB-100 BASIC テキスト -> シリアル変換モジュール形式 (LOAD形式) エンコーダ.

pb100_decode.py の逆変換。入力は通常の BASIC テキスト:

    [P0]
    10 K$=KEY
    20 IF K$="" THEN 10
    [P4]
    10 PRINT "[GAME OVER!]"

- [Pn] でバンク切替 (SAVE A 形式)。--mode save では単一プログラム。
- 文字列内では \\GE のようなエスケープ、\\\\ (0x71)、^ (0x05=↑) が使える。
- コード部の >= <= <> != は自動で \\GE \\LE \\NE に変換する。
- 予約語は前方一致でトークン化する (pbsavea.pl の splitEx と同じ方針)。

出力はリーダー ('o' の連続) を含むテキストストリーム。
--wrap 64 で Tera Term ログ風に CRLF 折り返しする。

使い方:
  python3 pb100_encode.py input.bas -o output.load.txt [--mode savea|save]
                            [--name NAME] [--leader1 160] [--leader2 112]
"""
import argparse
import re
import sys

# 文字コード表 (pbsavea.pl の @code と同一内容)
CHARS = {0x00: " ", 0x01: "+", 0x02: "-", 0x03: "*", 0x04: "/",
         0x05: "\\UA", 0x06: "!", 0x07: '"', 0x08: "#", 0x09: "$",
         0x0A: ">", 0x0B: "\\GE", 0x0C: "=", 0x0D: "\\LE", 0x0E: "<",
         0x0F: "\\NE",
         0x1A: ".", 0x1B: "\\PI", 0x1C: ")", 0x1D: "(", 0x1E: "\\EM",
         0x1F: "\\EX",
         0x5C: "?", 0x5D: ",", 0x5E: ";", 0x5F: ":",
         0x60: "\\CI", 0x61: "\\SG", 0x62: "\\DG", 0x63: "\\TR",
         0x64: "@", 0x65: "\\CR", 0x66: "\\DV", 0x67: "\\SP",
         0x68: "\\LA", 0x69: "\\HT", 0x6A: "\\DI", 0x6B: "\\CL",
         0x6C: "\\MU", 0x6D: "\\OM", 0x6E: "\\DA", 0x6F: "\\RA",
         0x70: "%", 0x71: "\\", 0x72: "\\SQ", 0x73: "[", 0x74: "&",
         0x75: "_", 0x76: "'", 0x77: "\\DT", 0x78: "]", 0x79: "\\BX"}
for i in range(10):
    CHARS[0x10 + i] = str(i)
for i in range(26):
    CHARS[0x20 + i] = chr(ord("A") + i)
    CHARS[0x40 + i] = chr(ord("a") + i)

# テキスト -> コードの逆引き。単一文字とエスケープ (\XX) を分けて持つ
CHAR1 = {}    # 1文字 -> code
ESCAPE = {}   # "\GE" のような3文字 -> code
for code, text in CHARS.items():
    if len(text) == 1:
        CHAR1.setdefault(text, code)
    elif len(text) == 3 and text.startswith("\\"):
        ESCAPE[text.upper()] = code
# 別名 (字形そのものや ^ でも書けるように)
CHAR1.update({"×": 0x03, "÷": 0x04, "↑": 0x05, "π": 0x1B,
              "≥": 0x0B, "≤": 0x0D, "≠": 0x0F})

TOKENS = {
    0x80: "SIN", 0x81: "COS", 0x82: "TAN", 0x83: "ASN", 0x84: "ACS",
    0x85: "ATN", 0x86: "LOG", 0x87: "LN", 0x88: "EXP", 0x89: "SQR",
    0x8A: "INT", 0x8B: "FRAC", 0x8C: "ABS", 0x8D: "SGN", 0x8E: "RND",
    0x8F: "RAN#", 0x90: "LEN(", 0x91: "VAL(", 0x92: "MID(", 0x93: "KEY",
    0x94: "CSR", 0x95: "TO", 0x96: "STEP", 0x97: "THEN",
    0xA0: "FOR", 0xA1: "NEXT", 0xA2: "GOTO", 0xA3: "GOSUB", 0xA4: "RETURN",
    0xA5: "IF", 0xA6: "PRINT", 0xA7: "INPUT", 0xA8: "MODE", 0xA9: "STOP",
    0xAA: "END",
    0xB0: "VAC", 0xB1: "SET", 0xB2: "PUT", 0xB3: "GET",
    0xC0: "DEFM", 0xC1: "SAVE", 0xC2: "LOAD", 0xC3: "VER", 0xC4: "LIST",
    0xC5: "RUN", 0xC6: "CLEAR",
}
TOKEN_NAMES = sorted(TOKENS.items(), key=lambda kv: -len(kv[1]))


def encode_string_content(s: str) -> list:
    """文字列の中身 (引用符の内側) をコード列にする."""
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == "\\" and i + 1 < len(s) and s[i + 1] == "\\":
            out.append(0x71)
            i += 2
        elif c == "\\" and i + 2 < len(s) + 1 and s[i:i + 3].upper() in ESCAPE:
            out.append(ESCAPE[s[i:i + 3].upper()])
            i += 3
        elif c == "^":
            out.append(0x05)
            i += 1
        elif c in CHAR1:
            out.append(CHAR1[c])
            i += 1
        else:
            raise ValueError(f"文字列内に変換できない文字: {c!r}")
    return out


def encode_statement(s: str) -> list:
    """1行分の文テキストを行番号なしでコード列にする."""
    # 複合演算子をエスケープに置換 (文字列の外側だけのつもりで全体に適用
    # すると文字列内も書き換えてしまうので、走査しながら処理する)
    out, i = [], 0
    while i < len(s):
        c = s[i]
        if c == " ":
            i += 1
        elif c == '"':
            j = s.index('"', i + 1)
            out.append(0x07)
            out += encode_string_content(s[i + 1:j])
            out.append(0x07)
            i = j + 1
        elif s.startswith((">=", "<=", "<>", "!="), i):
            op = {">=": "\\GE", "<=": "\\LE", "<>": "\\NE",
                  "!=": "\\NE"}[s[i:i + 2]]
            out.append(ESCAPE[op])
            i += 2
        elif c == ":":
            out.append(0xFE)   # ステートメントデリミタ
            i += 1
        elif c == "^":
            out.append(0x05)
            i += 1
        elif c == "\\":
            if i + 1 < len(s) and s[i + 1] == "\\":
                out.append(0x71)
                i += 2
            elif s[i:i + 3].upper() in ESCAPE:
                out.append(ESCAPE[s[i:i + 3].upper()])
                i += 3
            else:
                raise ValueError(f"不明なエスケープ: {s[i:i+3]!r}")
        elif c.isalpha():
            # 予約語の最長前方一致を試し、ダメなら1文字ずつ
            rest = s[i:].upper()
            for code, name in TOKEN_NAMES:
                if rest.startswith(name):
                    out.append(code)
                    i += len(name)
                    break
            else:
                out.append(CHAR1[c])
                i += 1
        elif c in CHAR1:
            out.append(CHAR1[c])
            i += 1
        else:
            raise ValueError(f"変換できない文字: {c!r}")
    return out


def bcd2(n: int):
    """行番号 -> 2バイト BCD (下位2桁, 上位2桁)."""
    lo, hi = n % 100, n // 100
    return [(lo // 10) * 16 + lo % 10, (hi // 10) * 16 + hi % 10]


def parse_source(text: str):
    """{bank: [ (lineno, [codes...]), ... ]} と先頭行番号を返す."""
    banks = {b: [] for b in range(10)}
    bank = 0
    first_lineno = None
    for raw in text.splitlines():
        line = raw.strip()
        if not line:
            continue
        m = re.fullmatch(r"\[P([0-9])\]", line)
        if m:
            bank = int(m.group(1))
            continue
        m = re.match(r"^(\d+)\s*:?\s*(.*)$", line)
        if not m:
            raise ValueError(f"行番号のない行: {raw!r}")
        # 行番号の直後の ':' は pbsavea.pl 形式の区切りで、文ではない
        # (デコーダの出力がそのまま入力になるようにするための措置)
        lineno, stmt = int(m.group(1)), m.group(2)
        if first_lineno is None:
            first_lineno = lineno
        banks[bank].append(bcd2(lineno) + encode_statement(stmt) + [0xFF])
    return banks, first_lineno or 0


def build(mode: str, name, banks, first_lineno: int, eof00: bool = False):
    """(名前セグメント, [データセグメント...]) をバイト列で返す.

    終端は F0 が原則。WAV 形式 (pbsavea.pl) では F0 の後にエンドマーク
    0x00 が付くが、モジュール形式の実機ログは F0 で終わっており、
    0x00 を付けると実機が転送終了を認識できず待ち続けることが
    確認されたため、デフォルトでは付けない (--eof00 で付ける)。
    """
    tail = [0xF0, 0x00] if eof00 else [0xF0]
    if mode == "savea":
        kind = 0xF0
        body = bytearray([0x02])
        for b in range(10):
            for line_bytes in banks[b]:
                body.extend(line_bytes)
            body.append(0xE0)
        body.extend(tail)
        data_segs = [bytes(body)]
    else:  # save: 単一プログラム、63バイト単位に分割
        kind = 0xD0
        prog = bytearray()
        for b in range(10):
            for line_bytes in banks[b]:
                prog.extend(line_bytes)
        data_segs = []
        chunks = [prog[i:i + 63] for i in range(0, len(prog), 63)] or [b""]
        for idx, chunk in enumerate(chunks):
            last = idx == len(chunks) - 1
            seg = bytearray([0x02])
            seg.extend(chunk)
            seg.append(0xF0 if last else 0xF1)
            if last and eof00:
                seg.append(0x00)
            data_segs.append(bytes(seg))
    if name:
        name_codes = []
        for ch in name[:8]:
            name_codes += encode_string_content(ch)
        head = bytes([kind + min(len(name), 8)]) + bytes(
            (name_codes + [0] * 8)[:8]) + bytes(bcd2(first_lineno))
    elif mode == "savea":
        head = bytes([0xFF]) + bytes(8) + bytes(bcd2(first_lineno))
    else:
        head = bytes([kind]) + bytes(8) + bytes(bcd2(first_lineno))
    return head, data_segs


def encode_word(b: int) -> str:
    """1バイト -> 12ビットワード -> 2文字."""
    parity = bin(b).count("1") % 2
    w = (b << 1) | (parity << 9) | (3 << 10)
    return chr(0x30 + (w & 0x3F)) + chr(0x30 + ((w >> 6) & 0x3F))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("infile")
    ap.add_argument("-o", "--outfile")
    ap.add_argument("--mode", choices=["savea", "save"], default="savea")
    ap.add_argument("--name", help="ファイル名 (省略時: savea は名前なし)")
    ap.add_argument("--leader1", type=int, default=160, help="先頭リーダーのワード数")
    ap.add_argument("--leader2", type=int, default=112, help="セグメント間リーダーのワード数")
    ap.add_argument("--wrap", type=int, default=64, help="指定文字数で CRLF 折り返し (0で無効)")
    ap.add_argument("--eof00", action="store_true",
                    help="F0 の後にエンドマーク 0x00 を付ける (WAV 形式用)")
    args = ap.parse_args()

    text = open(args.infile, encoding="utf-8").read()
    banks, first_lineno = parse_source(text)
    head, data_segs = build(args.mode, args.name, banks, first_lineno,
                            eof00=args.eof00)

    stream = "o" * (2 * args.leader1) + "".join(map(encode_word, head))
    for seg in data_segs:
        stream += "o" * (2 * args.leader2) + "".join(map(encode_word, seg))
    if args.wrap:
        stream = "\r\n".join(
            stream[i:i + args.wrap] for i in range(0, len(stream), args.wrap)) + "\r\n"

    if args.outfile:
        with open(args.outfile, "w", newline="") as f:
            f.write(stream)
    else:
        sys.stdout.write(stream + "\n")
    print(f"name segment: {head.hex(' ')}", file=sys.stderr)
    for i, seg in enumerate(data_segs):
        print(f"data segment {i}: {len(seg)} bytes: {seg.hex(' ')}",
              file=sys.stderr)


if __name__ == "__main__":
    main()
