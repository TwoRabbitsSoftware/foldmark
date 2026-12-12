// SPDX-License-Identifier: AGPL-3.0-or-later
//
// Makes the form test files of WO-21 (F-50) with the JDK alone (no library): `java MakeFormSamples.java <output folder>`.
//   form-fields.pdf  every kind of field F-50 fills: a text field of 5 characters, a text field at the foot of the page, a multi-line text, a check box, two radio groups (one that cannot be switched off), a drop-down with export values,
//                    an editable drop-down, a multi-select list, a read-only text, and on page 2 a field with a qualified name ("section.p2name")
//   xfa-hybrid.pdf   an AcroForm (text field, check box) with an XFA template next to it: a hybrid form
//   form-list-parent.pdf  a multi-select list as some form tools write it: the field (with its choices, /Opt) is the parent, and two boxes on the page are its kids; no appearance (K19)
//   form-list-two-pages.pdf  the same list with the second box on a second page (K21)
//   form-list-need-appearances.pdf  the same as form-list-parent.pdf with an empty second page, in a form that asks viewers to draw all fields (/NeedAppearances, K22)
//   form-two-pages.pdf  a check box, a button group and a text field, each with a box on page 1 and one on page 2 (K24)
//   form-choice-names.pdf  drop-downs and multi-select lists whose choices have a saved value and another name to show, on one page and on two pages (K26)
//   form-choice-names-need-appearances.pdf  the same with a choice made in each field and /NeedAppearances (K26); form-choice-names-preset.pdf is the same without /NeedAppearances
//   form-choice-names-authored.pdf  the preset one whose drop-down boxes come with a red drawing of the name, as an author's tool draws them; form-choice-names-authored-need-appearances.pdf also has /NeedAppearances
//   xfa-pure.pdf     an XFA template and NO fields, and the "please wait" page Adobe's tools leave for a viewer that cannot show XFA: a pure XFA form
// Classic cross-reference table, no compression, no dates: the same bytes every run. Sample text uses place names only.
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class MakeFormSamples {
    /** A PDF made of numbered objects, written with a classic cross-reference table. */
    static final class Pdf {
        final List<byte[]> objects = new ArrayList<>();

        int reserve() {
            objects.add(null);
            return objects.size();
        }

        void set(int number, String body) {
            objects.set(number - 1, body.getBytes(StandardCharsets.ISO_8859_1));
        }

        int add(String body) {
            int n = reserve();
            set(n, body);
            return n;
        }

        void setStream(int number, String dictionaryEntries, String content) {
            byte[] data = content.getBytes(StandardCharsets.ISO_8859_1);
            String head = "<< " + dictionaryEntries + " /Length " + data.length + " >>\nstream\n";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes(head.getBytes(StandardCharsets.ISO_8859_1));
            out.writeBytes(data);
            out.writeBytes("\nendstream".getBytes(StandardCharsets.ISO_8859_1));
            objects.set(number - 1, out.toByteArray());
        }

        int addStream(String dictionaryEntries, String content) {
            int n = reserve();
            setStream(n, dictionaryEntries, content);
            return n;
        }

        byte[] write(int root) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.writeBytes("%PDF-1.7\n%âãÏÓ\n".getBytes(StandardCharsets.ISO_8859_1));
            int[] offsets = new int[objects.size()];
            for (int i = 0; i < objects.size(); i++) {
                offsets[i] = out.size();
                out.writeBytes(((i + 1) + " 0 obj\n").getBytes(StandardCharsets.ISO_8859_1));
                out.writeBytes(objects.get(i));
                out.writeBytes("\nendobj\n".getBytes(StandardCharsets.ISO_8859_1));
            }
            int xref = out.size();
            StringBuilder x = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
            for (int o : offsets) x.append(String.format("%010d 00000 n \n", o));
            x.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root ").append(root).append(" 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
            out.writeBytes(x.toString().getBytes(StandardCharsets.ISO_8859_1));
            return out.toByteArray();
        }
    }

    /** A PDF text string: ASCII as it is, anything else as UTF-16BE with a byte order mark. */
    static String text(String s) {
        boolean ascii = s.chars().allMatch(c -> c < 128 && c != '(' && c != ')' && c != '\\');
        if (ascii) return "(" + s + ")";
        StringBuilder h = new StringBuilder("<FEFF");
        for (char c : s.toCharArray()) h.append(String.format("%04X", (int) c));
        return h.append(">").toString();
    }

    static String rect(int l, int b, int r, int t) {
        return "[" + l + " " + b + " " + r + " " + t + "]";
    }

    /** Page content: a frame and a caption for each box, so every field is visible in any viewer, filled or not. */
    static String frames(String... entries) {
        StringBuilder c = new StringBuilder("0.5 w 0 G\nBT /F1 9 Tf 0 g\n");
        for (String e : entries) {
            String[] p = e.split(",", 3);
            c.append("1 0 0 1 ").append(p[0]).append(" ").append(p[1]).append(" Tm (").append(p[2]).append(") Tj\n");
        }
        return c.append("ET\n").toString();
    }

    static String box(int l, int b, int r, int t) {
        return l + " " + b + " " + (r - l) + " " + (t - b) + " re S\n";
    }

    // ---------------------------------------------------------------- form-fields.pdf

    static byte[] formFields() {
        Pdf pdf = new Pdf();
        int catalog = pdf.reserve();
        int pages = pdf.reserve();
        int page1 = pdf.reserve();
        int page2 = pdf.reserve();
        int font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        String resources = "<< /Font << /F1 " + font + " 0 R /Helv " + font + " 0 R >> >>";
        String da = "/DA (/Helv 11 Tf 0 g)";

        List<Integer> annots1 = new ArrayList<>();
        List<Integer> fields = new ArrayList<>();
        int pageAnnotArray = 0;

        // text field of 5 characters
        int code = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (code) /TU (Code, at most 5 characters) /MaxLen 5 /Rect " + rect(50, 770, 150, 790) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        // multi-line text
        int note = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (note) /TU (Note) /Ff 4096 /Rect " + rect(50, 690, 400, 750) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        // check box with an on-state named Yes
        int yes = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "0 G 1 w 2 2 m 14 14 l S 2 14 m 14 2 l S\n");
        int off = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "\n");
        int agree = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Btn /T (agree) /TU (I agree) /V /Off /AS /Off /Rect " + rect(50, 650, 66, 666) + " /F 4 /P " + page1 + " 0 R /MK << /BC [0] >> /AP << /N << /Yes " + yes + " 0 R /Off " + off + " 0 R >> >> >>");
        // radio group colour (can be switched off), kids red, green, blue
        int colour = pdf.reserve();
        List<Integer> colourKids = new ArrayList<>();
        String[] colours = {"red", "green", "blue"};
        for (int i = 0; i < colours.length; i++) {
            int on = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "0 g 4 4 8 8 re f\n");
            int kid = pdf.add("<< /Type /Annot /Subtype /Widget /Parent " + colour + " 0 R /AS /Off /Rect " + rect(50 + 40 * i, 610, 66 + 40 * i, 626) + " /F 4 /P " + page1 + " 0 R /MK << /BC [0] >> /AP << /N << /" + colours[i] + " " + on + " 0 R /Off " + off + " 0 R >> >> >>");
            colourKids.add(kid);
        }
        pdf.set(colour, "<< /FT /Btn /Ff 32768 /T (colour) /TU (Colour) /V /Off /Kids [" + refs(colourKids) + "] >>");
        // radio group size (cannot be switched off): small is selected
        int size = pdf.reserve();
        List<Integer> sizeKids = new ArrayList<>();
        String[] sizes = {"small", "large"};
        for (int i = 0; i < sizes.length; i++) {
            int on = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "0 g 4 4 8 8 re f\n");
            int kid = pdf.add("<< /Type /Annot /Subtype /Widget /Parent " + size + " 0 R /AS /" + (i == 0 ? "small" : "Off") + " /Rect " + rect(50 + 40 * i, 570, 66 + 40 * i, 586) + " /F 4 /P " + page1 + " 0 R /MK << /BC [0] >> /AP << /N << /" + sizes[i] + " " + on + " 0 R /Off " + off + " 0 R >> >> >>");
            sizeKids.add(kid);
        }
        pdf.set(size, "<< /FT /Btn /Ff 49152 /T (size) /TU (Size) /V /small /Kids [" + refs(sizeKids) + "] >>");
        // drop-down with export values
        int country = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Ch /T (country) /TU (Country) /Ff 131072 /Opt [[(RS) (Serbia)] [(DE) (Germany)] [(JP) (Japan)]] /Rect " + rect(50, 530, 200, 550) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        // editable drop-down
        int city = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Ch /T (city) /TU (Town) /Ff 393216 /Opt [" + text("Čačak") + " " + text("Šabac") + " " + text("Žabalj") + "] /Rect " + rect(50, 490, 200, 510) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        // multi-select list
        int towns = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Ch /T (towns) /TU (Towns) /Ff 2097152 /Opt [(Valjevo) " + text("Šabac") + " (Kragujevac) " + text("Niš") + "] /Rect " + rect(50, 400, 200, 470) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        // read-only text
        int ref = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (ref) /TU (Reference) /Ff 1 /V (REF-001) /Rect " + rect(50, 360, 150, 380) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        for (int a : new int[] {code, note, agree}) annots1.add(a);
        annots1.addAll(colourKids);
        annots1.addAll(sizeKids);
        // a text field at the foot of the page: the soft keyboard would cover it, so a test can show it does not
        int last = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (last) /TU (Last line) /Rect " + rect(50, 40, 250, 60) + " /F 4 /P " + page1 + " 0 R " + da + " /MK << /BC [0] >> >>");
        for (int a : new int[] {country, city, towns, ref, last}) annots1.add(a);
        for (int f : new int[] {code, note, agree, colour, size, country, city, towns, ref, last}) fields.add(f);

        // page 2: section.p2name
        int section = pdf.reserve();
        int p2name = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (p2name) /TU (Place on page 2) /Parent " + section + " 0 R /Rect " + rect(50, 770, 250, 790) + " /F 4 /P " + page2 + " 0 R " + da + " /MK << /BC [0] >> >>");
        pdf.set(section, "<< /T (section) /Kids [" + p2name + " 0 R] >>");
        fields.add(section);

        int content1 = pdf.addStream("", frames("50,795,Code (at most 5)", "50,755,Note", "70,654,I agree", "50,630,Colour: red green blue", "50,590,Size: small large", "50,555,Country", "50,515,Town (editable)", "50,475,Towns (several)", "50,385,Reference (read-only)", "50,65,Last line (at the foot of the page)")
            + box(50, 770, 150, 790) + box(50, 690, 400, 750) + box(50, 650, 66, 666) + box(50, 530, 200, 550) + box(50, 490, 200, 510) + box(50, 400, 200, 470) + box(50, 360, 150, 380) + box(50, 40, 250, 60));
        int content2 = pdf.addStream("", frames("50,795,Place on page 2") + box(50, 770, 250, 790));
        pdf.set(page1, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + content1 + " 0 R /Annots [" + refs(annots1) + "] >>");
        pdf.set(page2, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + content2 + " 0 R /Annots [" + p2name + " 0 R] >>");
        pdf.set(pages, "<< /Type /Pages /Kids [" + page1 + " 0 R " + page2 + " 0 R] /Count 2 >>");
        pdf.set(catalog, "<< /Type /Catalog /Pages " + pages + " 0 R /AcroForm << /Fields [" + refs(fields) + "] " + da + " /DR " + resources + " >> >>");
        return pdf.write(catalog);
    }

    // ---------------------------------------------------------------- form-list-parent.pdf

    /** @param twoPages the second box stands on a second page (K21). @param needAppearances the form asks viewers to draw all fields themselves (K22). */
    static byte[] listOnParent(boolean twoPages, boolean needAppearances) {
        Pdf pdf = new Pdf();
        int catalog = pdf.reserve();
        int pages = pdf.reserve();
        int first = pdf.reserve();
        // the form that asks for all fields to be drawn anew has a second page too, so that a viewer goes to it and comes back
        int other = twoPages || needAppearances ? pdf.reserve() : 0;
        int second = twoPages ? other : first;
        int font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        String resources = "<< /Font << /F1 " + font + " 0 R /Helv " + font + " 0 R >> >>";
        String da = "/DA (/Helv 11 Tf 0 g)";
        int towns = pdf.reserve();
        // both boxes are 150 x 70: the first at 50 across, the second at 250 (on its own page, when there are two)
        int a = pdf.add("<< /Type /Annot /Subtype /Widget /Parent " + towns + " 0 R /Rect " + rect(50, 400, 200, 470) + " /F 4 /P " + first + " 0 R /MK << /BC [0] >> >>");
        int b = pdf.add("<< /Type /Annot /Subtype /Widget /Parent " + towns + " 0 R /Rect " + rect(250, 400, 400, 470) + " /F 4 /P " + second + " 0 R /MK << /BC [0] >> >>");
        pdf.set(towns, "<< /FT /Ch /Ff 2097152 /T (towns) /TU (Towns) " + da + " /Opt [(Valjevo) " + text("Šabac") + " (Kragujevac) " + text("Niš") + "] /Kids [" + a + " 0 R " + b + " 0 R] >>");
        if (twoPages) {
            int one = pdf.addStream("", frames("50,475,Towns, the first box") + box(50, 400, 200, 470));
            int two = pdf.addStream("", frames("250,475,Towns, the second box, on its own page") + box(250, 400, 400, 470));
            pdf.set(first, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + one + " 0 R /Annots [" + a + " 0 R] >>");
            pdf.set(second, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + two + " 0 R /Annots [" + b + " 0 R] >>");
            pdf.set(pages, "<< /Type /Pages /Kids [" + first + " 0 R " + second + " 0 R] /Count 2 >>");
        } else {
            int contents = pdf.addStream("", frames("50,475,Towns, in two boxes") + box(50, 400, 200, 470) + box(250, 400, 400, 470));
            pdf.set(first, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + contents + " 0 R /Annots [" + a + " 0 R " + b + " 0 R] >>");
            if (needAppearances) {
                int more = pdf.addStream("", frames("50,475,A second page"));
                pdf.set(other, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + more + " 0 R >>");
                pdf.set(pages, "<< /Type /Pages /Kids [" + first + " 0 R " + other + " 0 R] /Count 2 >>");
            } else {
                pdf.set(pages, "<< /Type /Pages /Kids [" + first + " 0 R] /Count 1 >>");
            }
        }
        String asks = needAppearances ? " /NeedAppearances true" : "";
        pdf.set(catalog, "<< /Type /Catalog /Pages " + pages + " 0 R /AcroForm << /Fields [" + towns + " 0 R] " + da + " /DR " + resources + asks + " >> >>");
        return pdf.write(catalog);
    }

    // ---------------------------------------------------------------- form-two-pages.pdf

    /**
     * A check box ("copy"), a button group ("size": small, large), a text field ("town"), a multi-line text field ("address") and a drop-down ("river"), each one field with a box on page 1 and one on page 2
     * (K24, K25). The drop-down's choices are numbers for values and river names for what is shown.
     */
    static byte[] twoPageFields() {
        Pdf pdf = new Pdf();
        int catalog = pdf.reserve();
        int pages = pdf.reserve();
        int first = pdf.reserve();
        int second = pdf.reserve();
        int font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        String resources = "<< /Font << /F1 " + font + " 0 R /Helv " + font + " 0 R >> >>";
        String da = "/DA (/Helv 11 Tf 0 g)";
        int on = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "0 g 4 4 8 8 re f\n");
        int off = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "\n");
        int copy = pdf.reserve();
        int size = pdf.reserve();
        int town = pdf.reserve();
        int address = pdf.reserve();
        int river = pdf.reserve();
        String[] sizes = {"small", "large"};
        List<Integer> copyKids = new ArrayList<>();
        List<Integer> sizeKids = new ArrayList<>();
        List<Integer> townKids = new ArrayList<>();
        List<Integer> addressKids = new ArrayList<>();
        List<Integer> riverKids = new ArrayList<>();
        int[] page = {first, second};
        for (int i = 0; i < 2; i++) {
            String widget = "<< /Type /Annot /Subtype /Widget /F 4 /P " + page[i] + " 0 R /MK << /BC [0] >> /Parent ";
            copyKids.add(pdf.add(widget + copy + " 0 R /AS /Off /Rect " + rect(100, 700, 130, 730) + " /AP << /N << /Yes " + on + " 0 R /Off " + off + " 0 R >> >> >>"));
            sizeKids.add(pdf.add(widget + size + " 0 R /AS /Off /Rect " + rect(100, 640, 130, 670) + " /AP << /N << /" + sizes[i] + " " + on + " 0 R /Off " + off + " 0 R >> >> >>"));
            townKids.add(pdf.add(widget + town + " 0 R /Rect " + rect(100, 580, 300, 600) + " >>"));
            addressKids.add(pdf.add(widget + address + " 0 R /Rect " + rect(100, 480, 300, 550) + " >>"));
            riverKids.add(pdf.add(widget + river + " 0 R /Rect " + rect(100, 430, 300, 450) + " >>"));
        }
        pdf.set(copy, "<< /FT /Btn /T (copy) /TU (Send a copy) /V /Off /Kids [" + refs(copyKids) + "] >>");
        pdf.set(size, "<< /FT /Btn /Ff 49152 /T (size) /TU (Size) /V /Off /Kids [" + refs(sizeKids) + "] >>");
        pdf.set(town, "<< /FT /Tx /T (town) /TU (Town) " + da + " /Kids [" + refs(townKids) + "] >>");
        pdf.set(address, "<< /FT /Tx /Ff 4096 /T (address) /TU (Address) " + da + " /Kids [" + refs(addressKids) + "] >>");
        pdf.set(river, "<< /FT /Ch /Ff 131072 /T (river) /TU (River) /Opt [[(1) (Morava)] [(2) (Drina)] [(3) (Tisa)]] " + da + " /Kids [" + refs(riverKids) + "] >>");
        for (int i = 0; i < 2; i++) {
            int contents = pdf.addStream("", frames("100,735,Send a copy", "100,675,Size", "100,605,Town", "100,555,Address", "100,455,River") + box(100, 700, 130, 730) + box(100, 640, 130, 670) + box(100, 580, 300, 600)
                + box(100, 480, 300, 550) + box(100, 430, 300, 450));
            pdf.set(page[i], "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + contents + " 0 R /Annots ["
                + copyKids.get(i) + " 0 R " + sizeKids.get(i) + " 0 R " + townKids.get(i) + " 0 R " + addressKids.get(i) + " 0 R " + riverKids.get(i) + " 0 R] >>");
        }
        pdf.set(pages, "<< /Type /Pages /Kids [" + first + " 0 R " + second + " 0 R] /Count 2 >>");
        pdf.set(catalog, "<< /Type /Catalog /Pages " + pages + " 0 R /AcroForm << /Fields [" + copy + " 0 R " + size + " 0 R " + town + " 0 R " + address + " 0 R " + river + " 0 R] " + da + " /DR " + resources + " >> >>");
        return pdf.write(catalog);
    }

    // ---------------------------------------------------------------- form-choice-names.pdf

    /** A PDF text string: UTF-16 behind its byte order mark, as hex. */
    static String utf16(String text) {
        StringBuilder out = new StringBuilder("<FEFF");
        for (char c : text.toCharArray()) out.append(String.format("%04X", (int) c));
        return out.append(">").toString();
    }

    /**
     * Choices with a value to save and a name to show ([value name] pairs in /Opt), as form tools write countries, months or yes/no (K26): drop-downs "country" (page 1 only) and "river" (a box on each of two pages), and
     * multi-select lists "lakes" (page 1 only) and "ponds" (a box on each of two pages), and an editable drop-down "place" (page 1 only). With [preset] the fields hold a choice already (no drawing of it), with
     * [needAppearances] the form asks viewers to draw all fields themselves, and with [authored] the boxes of "country" and "river" come with a drawing of the choice's name in red, as an author's tool draws them.
     */
    static byte[] choiceNames(boolean preset, boolean needAppearances, boolean authored) {
        Pdf pdf = new Pdf();
        int catalog = pdf.reserve();
        int pages = pdf.reserve();
        int first = pdf.reserve();
        int second = pdf.reserve();
        int font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        String resources = "<< /Font << /F1 " + font + " 0 R /Helv " + font + " 0 R >> >>";
        String da = "/DA (/Helv 11 Tf 0 g)";
        int[] page = {first, second};
        String countryOpt = "[[(RS) (Serbia)] [(DE) (Germany)] [(JP) (Japan)]]";
        String riverOpt = "[[(1) (Morava)] [(2) (Drina)] [(3) (Tisa)] [(4) " + utf16("Đerdap") + "] [(5) " + utf16("Ђердап") + "]]";
        String lakesOpt = "[[(pal) (Palic)] [(lud) (Ludas)] [(zla) (Zlatar)] [(vla) (Vlasina)]]";
        String pondsOpt = "[[(a) (Zobnatica)] [(b) (Borsko)] [(c) (Sava)] [(d) (Gruza)]]";
        int country = pdf.reserve();
        int river = pdf.reserve();
        int lakes = pdf.reserve();
        int ponds = pdf.reserve();
        int place = pdf.reserve();
        String placeOpt = "[[(1) (Valjevo)] [(2) (Sabac)] [(3) (Kragujevac)]]";
        // what an author's tool draws for the choice made: the name, in red
        int[] drawn = {0, 0};
        if (authored) {
            String[] names = {"Germany", "Tisa"};
            for (int f = 0; f < 2; f++) {
                drawn[f] = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 200 20] /Resources " + resources, "/Tx BMC q 1 w 0 G .5 .5 199 19 re s BT 1 0 0 rg /Helv 11 Tf 2 6.7 Td (" + names[f] + ") Tj ET Q EMC\n");
            }
        }
        List<List<Integer>> kids = new ArrayList<>();
        for (int i = 0; i < 5; i++) kids.add(new ArrayList<>());
        int[] fields = {country, river, lakes, ponds, place};
        // [left, foot, right, top] of each field's box; only "river" and "ponds" have a box on page 2
        int[][] rects = {{100, 700, 300, 720}, {100, 640, 300, 660}, {100, 540, 300, 620}, {100, 420, 300, 500}, {100, 330, 300, 350}};
        for (int i = 0; i < 2; i++) {
            for (int f = 0; f < 5; f++) {
                if (i == 1 && f != 1 && f != 3) continue;
                int[] r = rects[f];
                String ap = authored && f < 2 ? " /AP << /N " + drawn[f] + " 0 R >>" : "";
                kids.get(f).add(pdf.add("<< /Type /Annot /Subtype /Widget /F 4 /P " + page[i] + " 0 R /MK << /BC [0] >> /Parent " + fields[f] + " 0 R /Rect " + rect(r[0], r[1], r[2], r[3]) + ap + " >>"));
            }
        }
        pdf.set(country, "<< /FT /Ch /Ff 131072 /T (country) /TU (Country) /Opt " + countryOpt + (preset ? " /V (DE)" : "") + " " + da + " /Kids [" + refs(kids.get(0)) + "] >>");
        pdf.set(river, "<< /FT /Ch /Ff 131072 /T (river) /TU (River) /Opt " + riverOpt + (preset ? " /V (3)" : "") + " " + da + " /Kids [" + refs(kids.get(1)) + "] >>");
        pdf.set(lakes, "<< /FT /Ch /Ff 2097152 /T (lakes) /TU (Lakes) /Opt " + lakesOpt + (preset ? " /V [(lud) (zla)] /I [1 2]" : "") + " " + da + " /Kids [" + refs(kids.get(2)) + "] >>");
        pdf.set(ponds, "<< /FT /Ch /Ff 2097152 /T (ponds) /TU (Ponds) /Opt " + pondsOpt + (preset ? " /V (b) /I [1]" : "") + " " + da + " /Kids [" + refs(kids.get(3)) + "] >>");
        pdf.set(place, "<< /FT /Ch /Ff 393216 /T (place) /TU (Place) /Opt " + placeOpt + " " + da + " /Kids [" + refs(kids.get(4)) + "] >>");
        for (int i = 0; i < 2; i++) {
            String labels = i == 0 ? frames("100,725,Country", "100,665,River", "100,625,Lakes", "100,505,Ponds", "100,355,Place") : frames("100,665,River", "100,505,Ponds");
            String frame = i == 0 ? box(100, 700, 300, 720) + box(100, 640, 300, 660) + box(100, 540, 300, 620) + box(100, 420, 300, 500) + box(100, 330, 300, 350) : box(100, 640, 300, 660) + box(100, 420, 300, 500);
            int contents = pdf.addStream("", labels + frame);
            StringBuilder annots = new StringBuilder();
            for (int f = 0; f < 5; f++) {
                if (i == 1 && f != 1 && f != 3) continue;
                annots.append(kids.get(f).get(i)).append(" 0 R ");
            }
            pdf.set(page[i], "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + contents + " 0 R /Annots [" + annots + "] >>");
        }
        pdf.set(pages, "<< /Type /Pages /Kids [" + first + " 0 R " + second + " 0 R] /Count 2 >>");
        pdf.set(catalog, "<< /Type /Catalog /Pages " + pages + " 0 R /AcroForm << /Fields [" + country + " 0 R " + river + " 0 R " + lakes + " 0 R " + ponds + " 0 R " + place + " 0 R] " + da + " /DR " + resources
            + (needAppearances ? " /NeedAppearances true" : "") + " >> >>");
        return pdf.write(catalog);
    }

    // ---------------------------------------------------------------- the XFA files

    static final String XFA_TEMPLATE = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        + "<xdp:xdp xmlns:xdp=\"http://ns.adobe.com/xdp/\"><template xmlns=\"http://www.xfa.org/schema/xfa-template/3.3/\">"
        + "<subform name=\"form1\" layout=\"tb\"><pageSet><pageArea name=\"Page1\"><contentArea x=\"0.25in\" y=\"0.25in\" w=\"8in\" h=\"10.5in\"/></pageArea></pageSet>"
        + "<field name=\"fullName\" w=\"3in\" h=\"0.3in\"><ui><textEdit/></ui></field>"
        + "<field name=\"agree\" w=\"0.3in\" h=\"0.3in\"><ui><checkButton/></ui></field></subform></template></xdp:xdp>\n";

    static byte[] xfa(boolean pure) {
        Pdf pdf = new Pdf();
        int catalog = pdf.reserve();
        int pages = pdf.reserve();
        int page = pdf.reserve();
        int font = pdf.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        String resources = "<< /Font << /F1 " + font + " 0 R /Helv " + font + " 0 R >> >>";
        int xfaStream = pdf.addStream("", XFA_TEMPLATE);
        String acro;
        String annots = "";
        String content;
        if (pure) {
            acro = "<< /XFA " + xfaStream + " 0 R /Fields [] >>";
            content = frames("50,780,Please wait...", "50,760,If this message is not eventually replaced by the proper contents of the document, your PDF viewer may not be able to display this type of document.");
        } else {
            int name = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Tx /T (fullName) /TU (Full name) /Rect " + rect(50, 770, 250, 790) + " /F 4 /P " + page + " 0 R /DA (/Helv 11 Tf 0 g) /MK << /BC [0] >> >>");
            int yes = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "0 G 1 w 2 2 m 14 14 l S 2 14 m 14 2 l S\n");
            int off = pdf.addStream("/Type /XObject /Subtype /Form /BBox [0 0 16 16] /Resources << >>", "\n");
            int agree = pdf.add("<< /Type /Annot /Subtype /Widget /FT /Btn /T (agree) /TU (I agree) /V /Off /AS /Off /Rect " + rect(50, 730, 66, 746) + " /F 4 /P " + page + " 0 R /MK << /BC [0] >> /AP << /N << /Yes " + yes + " 0 R /Off " + off + " 0 R >> >> >>");
            acro = "<< /XFA " + xfaStream + " 0 R /Fields [" + name + " 0 R " + agree + " 0 R] /DA (/Helv 11 Tf 0 g) /DR " + resources + " >>";
            annots = " /Annots [" + name + " 0 R " + agree + " 0 R]";
            content = frames("50,795,Full name (an XFA form with a fallback)", "70,734,I agree") + box(50, 770, 250, 790) + box(50, 730, 66, 746);
        }
        int contents = pdf.addStream("", content);
        pdf.set(page, "<< /Type /Page /Parent " + pages + " 0 R /MediaBox [0 0 595 842] /Resources " + resources + " /Contents " + contents + " 0 R" + annots + " >>");
        pdf.set(pages, "<< /Type /Pages /Kids [" + page + " 0 R] /Count 1 >>");
        pdf.set(catalog, "<< /Type /Catalog /Pages " + pages + " 0 R /AcroForm " + acro + (pure ? " /NeedsRendering true" : "") + " >>");
        return pdf.write(catalog);
    }

    static String refs(List<Integer> numbers) {
        StringBuilder s = new StringBuilder();
        for (int n : numbers) s.append(s.length() == 0 ? "" : " ").append(n).append(" 0 R");
        return s.toString();
    }

    public static void main(String[] args) throws IOException {
        Path out = Path.of(args.length > 0 ? args[0] : ".");
        Files.createDirectories(out);
        Files.write(out.resolve("form-fields.pdf"), formFields());
        Files.write(out.resolve("xfa-hybrid.pdf"), xfa(false));
        Files.write(out.resolve("xfa-pure.pdf"), xfa(true));
        Files.write(out.resolve("form-list-parent.pdf"), listOnParent(false, false));
        Files.write(out.resolve("form-list-two-pages.pdf"), listOnParent(true, false));
        Files.write(out.resolve("form-list-need-appearances.pdf"), listOnParent(false, true));
        Files.write(out.resolve("form-two-pages.pdf"), twoPageFields());
        Files.write(out.resolve("form-choice-names.pdf"), choiceNames(false, false, false));
        Files.write(out.resolve("form-choice-names-need-appearances.pdf"), choiceNames(true, true, false));
        Files.write(out.resolve("form-choice-names-preset.pdf"), choiceNames(true, false, false));
        Files.write(out.resolve("form-choice-names-authored-need-appearances.pdf"), choiceNames(true, true, true));
        Files.write(out.resolve("form-choice-names-authored.pdf"), choiceNames(true, false, true));
        System.out.println("wrote form-fields.pdf, form-list-*.pdf (3), form-two-pages.pdf, form-choice-names*.pdf (5), xfa-hybrid.pdf, xfa-pure.pdf to " + out.toAbsolutePath());
    }
}
