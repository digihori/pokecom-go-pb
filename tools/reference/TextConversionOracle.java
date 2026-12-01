import java.math.BigDecimal;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.regex.Pattern;

/** Independent reference for decimal text conversion; not an execution of the old BASIC parser. */
class TextConversionOracle {
    private static String encode(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }
    private static String decimal(String text) {
        try { return encode(new BigDecimal(text).toString()); }
        catch (NumberFormatException e) { return "-"; }
    }
    public static void main(String[] args) {
        var inputs = new ArrayList<String>();
        for (String s: new String[]{"12.34","-12.34","+12.34",".5","12E3","-12E3","12PB","-12PB","", " 12","12 ","1.2500","-0.00","1E3","1.00E3","0E+3","00012.3400","+.5","-.5","1.","1.2300E-7","1.2300E+3","-0E-7","1000","1e+2","abc","00PB","-1E-99","1E-99","9.999999999E99"}) inputs.add(s);
        for (int scale: new int[]{0,1,2,5,6,7,8,12,30}) for (String coefficient: new String[]{"0","1","12300","-12300"}) inputs.add(new BigDecimal(coefficient).scaleByPowerOfTen(-scale).toString());
        for (String s: inputs) {
            var matcher=Pattern.compile("^\\d+").matcher(s);
            String legacy=matcher.find()?matcher.group():s;
            System.out.println(encode(s)+"\t"+decimal(s)+"\t"+decimal(legacy));
        }
    }
}
