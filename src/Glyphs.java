package dev.spellmeout.ime;

/** Long-press choices in selection order. The printed hint stays under the finger. */
final class Glyphs {
    private static final String[] NONE = new String[0];
    private static final int LIMIT = 6;

    private Glyphs() {}

    static String[] options(String key, String hint, boolean russian, boolean shift) {
        // Key tags for actions and the emoji palette are not individual text keys.
        if (key.length() != 1 || key.equals(" ")) return NONE;
        String variants = hint == null ? symbols(key, russian)
                : accents(key) + symbols(hint.equals("emoji") ? key : hint, russian);
        int first = hint == null ? 0 : 1;
        int count = Math.min(LIMIT, first + variants.length());
        if (count == 0) return NONE;
        String[] result = new String[count];
        if (first == 1) result[0] = hint;
        // The tables use one BMP character per cell. "emoji" is an action, not text.
        for (int i = first; i < count; i++)
            result[i] = String.valueOf(variants.charAt(i - first));
        if (shift) {
            for (int i = 0; i < count; i++) {
                if (result[i].length() != 1) continue;
                char c = result[i].charAt(0);
                result[i] = String.valueOf(c == 'ß' ? 'ẞ' : Character.toUpperCase(c));
            }
        }
        return result;
    }

    private static String accents(String key) {
        switch (key) {
            case "е": return "5є";
            case "ь": return "’'";
            case "у": return "ўүұ";
            case "к": return "қҡ";
            case "г": return "ґғ";
            case "н": return "ң";
            case "х": return "һ";
            case "а": return "ә";
            case "о": return "ө";
            case "и": return "ії";
            case "a": return "áàâäå";
            case "c": return "çćč";
            case "d": return "ďđ";
            case "e": return "éèêë€";
            case "i": return "íìîï";
            case "l": return "łľ";
            case "n": return "ñńň";
            case "o": return "óòôöø";
            case "r": return "řŕ";
            case "s": return "ßśšş";
            case "t": return "ťț";
            case "u": return "úùûü";
            case "y": return "ýÿ";
            case "z": return "žźż";
            default: return "";
        }
    }

    private static String symbols(String key, boolean russian) {
        switch (key) {
            case "1": return "¹½⅓¼⅛!";
            case "2": return "²⅔½@";
            case "3": return "³¾⅜#";
            case "4": return "⁴¼$";
            case "5": return "⁵⅝%";
            case "6": return "⁶⅙^";
            case "7": return "⁷⅞&";
            case "8": return "⁸⅛*";
            case "9": return "⁹(";
            case "0": return "°⁰)";
            case ".": return "…?!,;:";
            case ",": return ";:?!…";
            case ":": return ";…÷";
            case ";": return ":,…";
            case "!": return "¡?‼";
            case "?": return "¿!‽";
            case "\"": return russian ? "«»„“”" : "“”„«»";
            case "'": return "‘’`‹›";
            case "`": return "'´~";
            case "@": return "#&©";
            case "#": return "№♯";
            case "№": return "#§";
            case "&": return "§¶+";
            case "%": return "‰‱";
            case "₽": return "$€£¥¢";
            case "$": return "€£¥₽¢";
            case "€": return "$₽£¥¢";
            case "£": return "$€₽¥¢";
            case "¢": return "$€₽£¥";
            case "-": return "—–_−‑";
            case "_": return "—–-";
            case "+": return "±=×";
            case "*": return "×·•★";
            case "×": return "*·÷";
            case "÷": return "/:×";
            case "/": return "\\÷|";
            case "\\": return "/|";
            case "|": return "¦/\\";
            case "=": return "≠≈≡≤≥";
            case "~": return "≈≃∼";
            case "^": return "²³↑";
            case "°": return "′″º";
            case "√": return "∛∜∞";
            case "π": return "Πλφ∞";
            case "∆": return "δ▲▼";
            case "(": return "[{<«";
            case ")": return "]}>»";
            case "[": return "({<«";
            case "]": return ")}>»";
            case "{": return "([<«";
            case "}": return ")]>»";
            case "<": return "≤«‹←";
            case ">": return "≥»›→";
            case "•": return "·◦●○▪";
            case "§": return "¶№†";
            case "©": return "®™℗";
            case "®": return "©™℗";
            default: return "";
        }
    }
}
