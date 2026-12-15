# PB BASIC V2 test. This file replaces all banks. Back up your programs first.
# Run P0 in V1 + V2 extensions or strict V2. Strict V1 should report ERR2.
# At PRESS A, press EXE and hold A until V2 OK appears.
# Expected tones: BEEP 0 (1200 Hz), then BEEP 1 (2400 Hz).
# To test WAV transfer, use V1 + V2 extensions or strict V2 and encode with SAVE A.

[P0]
10 REM  V2: "TEST"
20 READ A,$,B
30 LET C$=MID$(2,2):LET D$=STR$(A)
40 IF C$<>"BC" THEN 900
50 IF D$<>"1" THEN 900
60 IF B<>7 THEN 900
70 LET E=0:ON 1 GOSUB 200,900
80 ON 2 GOSUB 900,#1
90 IF E<>3 THEN 900
100 RESTORE:READ F
110 IF F<>1 THEN 900
120 ON 2 GOTO 900,140
130 GOTO 900
140 PRINT "PRESS A"
150 LET K$=KEY$
160 IF K$<>"A" THEN 150
170 IF K$="A" THEN PRINT "V2 OK"
180 END
200 LET E=E+1:RETURN
800 DATA 1,"ABCD",7
900 PRINT "V2 FAIL":END

[P1]
10 RESTORE:READ G:LET E=E+G
20 BEEP 0:BEEP 1
30 RETURN
40 DATA 2
