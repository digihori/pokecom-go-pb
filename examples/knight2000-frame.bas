# LOAD replaces all ten banks. Back up existing programs first. Start with SHIFT 0 and press EXE at KNIGHT 2000.
[P0]
10 PRINT "KNIGHT 2000"
20 $="            [[[\BX            "
30 FOR A=0 TO 11
40 PRINT CSR 0;MID(16-A,12);
50 NEXT A
60 $="            \BX]]]            "
70 FOR A=11 TO 0 STEP -1
80 PRINT CSR 0;MID(13-A,12);
90 NEXT A
100 GOTO 20
