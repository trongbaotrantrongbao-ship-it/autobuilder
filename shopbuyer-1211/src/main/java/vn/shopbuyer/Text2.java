package vn.shopbuyer;

import java.text.Normalizer;
import java.util.Locale;

final class Text2 {
    /** Bỏ dấu tiếng Việt, mã màu §, chữ thường: "XÁC NHẬN" -> "xac nhan". */
    static String norm(String s) {
        if (s == null) return "";
        s = s.replaceAll("§.", "");
        StringBuilder sc = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) {                  // chữ nhỏ-hoa kiểu ꜱʜᴏᴘ -> shop
            int k = SMALLCAPS.indexOf(ch);
            sc.append(k >= 0 ? (char) ('a' + k) : ch);
        }
        s = sc.toString();
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).trim();
    }

    private static final String SMALLCAPS = "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21x\u028F\u1D22";

    static int firstInt(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private Text2() {}
}
