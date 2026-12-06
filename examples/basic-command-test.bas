# BASIC command test for Atelier. LOAD this file, select RUN, then press SHIFT 0.
# LOAD replaces all ten banks. Back up existing programs first.
' Press EXE when the STOP symbol is lit.
" At the three ? prompts enter 7, PB, and 123, in that order.
# Confirm each entry with EXE. Type the strings without quotation marks.
# At PRESS A, press EXE and then hold A until KEY OK appears.
# At ALL TESTS OK, press EXE to clear the LCD and return to input.
# A display such as P2 FAIL identifies the failing bank (P2).

[P0]
# Calls each test and checks that RETURN resumes within the same line.
10 Z=0:B=0
20 GOSUB 100:IF B<>1 THEN GOTO #9
30 GOSUB #1:GOSUB #2:GOSUB #3
40 GOSUB #4:GOTO #5
50 GOTO #9
100 B=B+1:RETURN

[P1]
# Assignment, arithmetic, comparisons, IF, GOTO, FOR/NEXT, STEP and local GOSUB.
10 Z=1:A=(2+3)*4/2-3^2
20 IF A<>1 THEN GOTO #9
30 IF A=1;GOTO 50
40 GOTO #9
50 A=0
60 FOR I=1 TO 3:GOSUB 200:NEXT I
70 FOR I=4 TO 2 STEP -2:GOSUB 200:NEXT I
80 FOR I=2 TO 1:A=999:NEXT I
90 IF A<>12 THEN GOTO #9
100 IF A<12 THEN GOTO #9
110 IF A<=11;GOTO #9
120 IF A>12 THEN GOTO #9
130 IF A>=12 THEN 150
140 GOTO #9
150 PRINT "FLOW OK":RETURN
200 A=A+I:RETURN

[P2]
# Numeric functions, DEG/RAD/GRA, rounding and random numbers.
10 Z=2:MODE 4
20 IF ABS(-3)<>3 THEN GOTO #9
30 IF SGN(-2)<>-1 THEN GOTO #9
40 IF INT(-1.2)<>-2 THEN GOTO #9
50 IF ABS(FRAC(-1.2)+0.2)>0.000001 THEN GOTO #9
60 IF SQR(81)<>9 THEN GOTO #9
70 IF ABS(LOG(100)-2)>0.000001 THEN GOTO #9
80 IF ABS(LN(EXP(1))-1)>0.000001 THEN GOTO #9
90 IF ABS(SIN(30)-0.5)>0.000001 THEN GOTO #9
100 IF ABS(COS(60)-0.5)>0.000001 THEN GOTO #9
110 IF ABS(TAN(45)-1)>0.000001 THEN GOTO #9
120 IF ABS(ASN(0.5)-30)>0.000001 THEN GOTO #9
130 IF ABS(ACS(0.5)-60)>0.000001 THEN GOTO #9
140 IF ABS(ATN(1)-45)>0.000001 THEN GOTO #9
150 MODE 5:IF ABS(SIN(PI/2)-1)>0.000001 THEN GOTO #9
160 MODE 6:IF ABS(ATN(1)-50)>0.000001 THEN GOTO #9
170 MODE 4:IF ABS(RND(PI,-3)-3.14)>0.000001 THEN GOTO #9
180 A=RAN#:IF A<0 THEN GOTO #9
190 IF A>=1 THEN GOTO #9
200 PRINT "MATH OK":RETURN

[P3]
# String assignment and concatenation, LEN, MID, MID$, STR$, VAL and PRINT.
10 Z=3:A$="PB":$=A$+"123"
20 IF LEN($)<>5 THEN GOTO #9
30 B$=MID(1,2):C$=MID$(3)
40 IF B$<>A$ THEN GOTO #9
50 IF VAL(C$)<>123 THEN GOTO #9
60 D$=STR$(VAL(C$)):IF D$<>"123" THEN GOTO #9
70 PRINT "TEXT";
80 PRINT "TEXT OK":RETURN

[P4]
# Numeric and string INPUT, numeric PRINT, and STOP/resume.
10 Z=4:INPUT N
20 IF N<>7 THEN GOTO #9
30 INPUT A$
40 IF A$<>"PB" THEN GOTO #9
50 INPUT $
60 IF $<>"123" THEN GOTO #9
70 PRINT N*VAL($)
80 PRINT "EXE AT STOP":STOP
90 PRINT "INPUT OK":RETURN

[P5]
# Bank GOTO lands here. Check the current key until the letter A is held.
10 Z=5:PRINT "PRESS A"
20 K=KEY:IF K<>65 THEN 20
30 K$=KEY$:IF K$<>"A" THEN 20
40 PRINT "KEY OK"
50 PRINT "ALL TESTS OK"

[P9]
10 PRINT "P"+STR$(Z)+" FAIL"
20 END
