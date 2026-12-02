package vn.shopbuyer;

import java.text.Normalizer;
import java.util.Locale;

final class Text2 {
    /** Bỏ dấu tiếng Việt, mã màu §, chữ thường: "XÁC NHẬN" -> "xac nhan". */
    static String norm(String s) {
        if (s == null) return "";
        s = s.replaceAll("§.", "");
        s = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).trim();
    }

    static int firstInt(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private Text2() {}
}
