package pb.evaluation

fun runProbeSmoke(): String {
    check(ExactDivisionProbe.divide("2","3").compareTo(DecimalProbe.parse("0.666666666667")) == 0)
    check(ProbeGlyphs.codes.size == 115)
    val machine = BasicProbeMachine(BasicProbeProgram.parse(BasicProbeSamples.source))
    var steps=0
    while (!machine.finished) {
        check(++steps < 100)
        if (machine.input != null) machine.acceptInput("2") else machine.step()
    }
    check(DecimalProbe.parse(machine.variables.getValue('A')).compareTo(DecimalProbe.parse("6.66666666667")) == 0)
    check(machine.subroutines.isEmpty() && machine.forLoops.isEmpty())
    return "{\"checks\":4,\"passed\":4,\"basicSteps\":$steps,\"glyphs\":115}"
}

/** Technical-host assertion without exposing the decimal library type to the UI. */
fun probeNumbersEqual(left:String,right:String):Boolean = DecimalProbe.parse(left).compareTo(DecimalProbe.parse(right))==0
