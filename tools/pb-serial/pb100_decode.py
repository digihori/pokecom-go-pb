#!/usr/bin/env python3
"""PB-100 シリアル変換モジュール受信ログ (LOAD形式) のデコーダ.

レイヤ構成:
  1) ログ中の 0x30-0x6F の文字だけを取り出す (CR/LF 等は同期用に読み飛ばす)
  2) 2文字 = 12ビットワード: word = (c0-0x30) | ((c1-0x30)<<6)
       bit0      : スタートビット (0)
       bit1-8    : データバイト (LSB first)
       bit9      : パリティ (偶数パリティ)
       bit10-11  : ストップビット (1,1)
     リーダーは全ビット1のワード (0xFFF) の繰り返し -> 'o' の連続になる
  3) ワード列をリーダーで区切り、名前セグメント / データセグメントに分ける
  4) データセグメントを PB-100 のファイル形式として解釈し、BASIC を復元する

デフォルトの出力は、そのまま pb100_encode.py (や pbsavea.pl) に
食わせられるリスト形式:

    [P0]
    10: K$=KEY
    20: IFK$=""THEN10

--detail を付けると、セグメントの16進ダンプやリーダー長などの
詳細表示になる。

使い方: python3 pb100_decode.py [--detail] teraterm.log
"""
import sys

DETAIL = "--detail" in sys.argv

# --- PB-100 トークン表 (0x80-0xCF) ---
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
    # 0xC3 は VER (VERIFY)。ウェブページの予約語表の VAR は誤記と
    # ユーザー本人が確認済み (2026-12-09)
    0xC0: "DEFM", 0xC1: "SAVE", 0xC2: "LOAD", 0xC3: "VER", 0xC4: "LIST",
    0xC5: "RUN", 0xC6: "CLEAR",
}

# --- 文字コード表 (PB-100) ---
# pbsavea.pl (ユーザー自作エンコーダ) の @code 表で確定したもの。
# エスケープ表記 (\GE 等) は Pokecom GO / PB-SIM 系の慣例に合わせる。
CHARS = {0x00: " ", 0x01: "+", 0x02: "-", 0x03: "*", 0x04: "/",
         # 0x03 の字形は ×、0x04 の字形は ÷ (テキスト表記は * /)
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
    CHARS[0x10 + i] = str(i)          # 数字
for i in range(26):
    CHARS[0x20 + i] = chr(ord("A") + i)  # 大文字
    CHARS[0x40 + i] = chr(ord("a") + i)  # 小文字


def decode_words(raw: bytes):
    """ログ -> (ワード列, エラー一覧). 0x30-0x6F 以外の文字は読み飛ばす."""
    chars = [b for b in raw if 0x30 <= b <= 0x6F]
    words, errors = [], []
    for i in range(0, len(chars) - 1, 2):
        w = (chars[i] - 0x30) | ((chars[i + 1] - 0x30) << 6)
        words.append(w)
        if w != 0xFFF:  # リーダーは全ビット1でフレーミング対象外
            data = (w >> 1) & 0xFF
            if w & 1:
                errors.append((i // 2, "start bit != 0"))
            if (w >> 10) & 3 != 3:
                errors.append((i // 2, "stop bits != 11"))
            if (bin(data).count("1") % 2) != ((w >> 9) & 1):
                errors.append((i // 2, "parity error"))
    return words, errors


def split_segments(words):
    """リーダー (0xFFF の連続) で区切ってデータバイト列のリストにする."""
    segs, cur, leader = [], [], 0
    for w in words:
        if w == 0xFFF:
            if cur:
                segs.append(bytes(cur))
                cur = []
            leader += 1
        else:
            if leader and DETAIL:
                print(f"  [leader: {leader} words]")
            leader = 0
            cur.append((w >> 1) & 0xFF)
    if cur:
        segs.append(bytes(cur))
    return segs


def detokenize(body: bytes) -> str:
    out = []
    for b in body:
        if b in TOKENS:
            out.append(TOKENS[b])
        elif b == 0xFE:
            out.append(":")
        elif b in CHARS:
            out.append(CHARS[b])
        else:
            out.append(f"\\x{b:02X}")
    return "".join(out)


def iter_lines(prog: bytes):
    """1プログラム分のバイト列から (行番号, 本文文字列) を順に返す."""
    lines, cur = [], []
    for b in prog:
        if b == 0xFF:  # 行終端
            lines.append(cur)
            cur = []
        else:
            cur.append(b)
    for line in lines:
        # 行番号は2バイトのパックBCD (下位2桁, 上位2桁の順)
        bcd = lambda b: (b >> 4) * 10 + (b & 0xF)
        lineno = bcd(line[0]) + bcd(line[1]) * 100
        yield lineno, detokenize(bytes(line[2:]))
    if cur:
        yield None, f"(unterminated: {bytes(cur).hex(' ')})"


def strip_segment(seg: bytes) -> bytes:
    """データセグメントの 0x02 と終端 (0xF0/0xF1) を除いた中身を返す.

    WAV 形式では F0 の後にエンドマーク 0x00 が1バイト続く
    (pbsavea.pl 参照) が、モジュール形式の実機ログは F0 で終わる。
    あってもなくても受理する。
    """
    if seg[-1] == 0x00 and seg[-2] in (0xF0, 0xF1):
        seg = seg[:-1]
    assert seg[0] == 0x02 and seg[-1] in (0xF0, 0xF1), seg.hex()
    return seg[1:-1]


def parse_save_a(seg: bytes):
    """SAVE A: 1つのデータセグメントに P0-P9 が 0xE0 区切りで入る."""
    body = strip_segment(seg)
    programs, cur = [], []
    for b in body:
        if b == 0xE0:      # プログラム終端 / 空プログラム
            programs.append(cur)
            cur = []
        else:
            cur.append(b)
    for no, prog in enumerate(programs):
        if not prog:
            if DETAIL:
                print(f"P{no}: (empty)")
            continue
        if DETAIL:
            for lineno, text in iter_lines(bytes(prog)):
                print(f"P{no} {lineno}: {text}")
        else:
            print(f"[P{no}]")
            for lineno, text in iter_lines(bytes(prog)):
                print(f"{lineno}: {text}")


def parse_save(segs):
    """SAVE (単一バンク): データセグメントが複数に分かれることがある.

    通常 SAVE のデータセグメントは最大63バイト単位で、途中のセグメント
    は 0xF1、最後は 0xF0 で終わる。行がセグメント境界をまたぐことも
    あるため、バイト列レベルで連結してから行に分解する。
    ページ区切り 0xE0 は入らない。
    """
    body = b"".join(strip_segment(s) for s in segs)
    for lineno, text in iter_lines(body):
        if DETAIL:
            print(f"P? {lineno}: {text}")
        else:
            print(f"{lineno}: {text}")


def main():
    path = [a for a in sys.argv[1:] if not a.startswith("--")][0]
    raw = open(path, "rb").read()
    words, errors = decode_words(raw)
    if DETAIL:
        print(f"words: {len(words)}, framing/parity errors: {len(errors)}")
        for e in errors[:10]:
            print("  error at word", e)
    segs = split_segments(words)
    if DETAIL:
        for i, seg in enumerate(segs):
            print(f"segment {i}: {len(seg)} bytes: {seg.hex(' ')}")
    head = segs[0]
    kind_code = head[0] >> 4
    kind = {0xD: "SAVE", 0xE: "PUT", 0xF: "SAVE A"}.get(kind_code, "?")
    if DETAIL:
        nlen = head[0] & 0xF
        name = "".join(CHARS.get(b, f"\\x{b:02X}") for b in head[1:9])
        print(f"name segment: type={kind}, len nibble={nlen} "
              f"(0xFF = SAVE A・名前なし), name field='{name}', "
              f"trailing={head[9]:02x} {head[10]:02x} (読み捨て)")
    if kind_code == 0xF:
        parse_save_a(segs[1])
    elif kind_code == 0xD:
        parse_save(segs[1:])
    else:
        print(f"{kind} 形式の本体デコードは未対応です")


if __name__ == "__main__":
    main()
