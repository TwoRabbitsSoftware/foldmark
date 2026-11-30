// SPDX-License-Identifier: AGPL-3.0-or-later
//
// Makes the sample file of every format of F-98 ("Other file types, read only") that can be made with the JDK alone (WO-29, M9c).
// Run with the team JDK 21, no libraries, from this folder (it reads from-phone/):   java MakeOtherSamples.java <output folder>
// Every byte is made here (no third-party content) and the same bytes come out every time (fixed times in the zip files, no random numbers).
// The sample text is place names only (R5-5): "Čačak Ćuprija Đurđevdan Šabac Žabalj", and its Cyrillic and Greek forms. The ASCII line "Cacak Cuprija Durdevdan Sabac Zabalj"
// is the one the tests search for ("Sabac").
// Not made here: JPEG 2000 and PKM (MuPDF itself writes them: OtherSampleMakerInstrumentedTest; their inputs are in from-phone/). JPEG XR is not on F-98's table for v1.

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

public class MakeOtherSamples {
    static File out;

    static final String LATIN = "Čačak Ćuprija Đurđevdan Šabac Žabalj";
    static final String ASCII = "Cacak Cuprija Durdevdan Sabac Zabalj";
    static final String[] PARAGRAPHS = {
        "Čačak Ćuprija Đurđevdan Šabac Žabalj. This sample file is made by the project and holds place names only.",
        "Cacak Cuprija Durdevdan Sabac Zabalj: the same names without the marks, the line the tests search for.",
        "Kraljevo Kragujevac Niš Novi Sad Subotica Zrenjanin Valjevo Vranje Leskovac Smederevo Pančevo Požarevac.",
    };

    public static void main(String[] args) throws Exception {
        out = new File(args[0]);
        out.mkdirs();
        text("sample.txt", String.join("\n\n", PARAGRAPHS) + "\n");
        text("sample.md", "# " + LATIN + "\n\n" + PARAGRAPHS[0] + "\n\n## Places\n\n- " + ASCII + "\n- Kraljevo\n- Niš\n\n| Place | Region |\n|---|---|\n| Čačak | Moravica |\n| Šabac | Mačva |\n\n" + PARAGRAPHS[1] + "\n");
        text("sample.html", html(false));
        text("sample.xhtml", html(true));
        text("sample.svg", svg());
        text("sample.fb2", fb2());
        epub();
        docx();
        xlsx();
        pptx();
        hwpx();
        xps();
        images();
        cbz();
        cbt();
        mobi();
        fontCheck();
        jbig2(picture(96, 64, 0));
        j2k();
    }

    // ---------------------------------------------------------------------------------------------------------------- helpers

    static void text(String name, String content) throws IOException {
        Files.write(new File(out, name).toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    static void bytes(String name, byte[] content) throws IOException {
        Files.write(new File(out, name).toPath(), content);
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    static final String PKG_RELS = "http://schemas.openxmlformats.org/package/2006/relationships";
    static final String PKG_TYPES = "http://schemas.openxmlformats.org/package/2006/content-types";
    static final String DOC_RELS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** A zip with fixed times, the entries in the order given; an entry may be STORED (the EPUB and HWPX "mimetype"). */
    static class Zip {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final ZipOutputStream zip = new ZipOutputStream(bytes);

        Zip add(String name, byte[] data, boolean stored) throws IOException {
            ZipEntry e = new ZipEntry(name);
            e.setTime(1_700_000_000_000L - (1_700_000_000_000L % 86_400_000L));
            if (stored) {
                e.setMethod(ZipEntry.STORED);
                e.setSize(data.length);
                e.setCompressedSize(data.length);
                CRC32 crc = new CRC32();
                crc.update(data);
                e.setCrc(crc.getValue());
            }
            zip.putNextEntry(e);
            zip.write(data);
            zip.closeEntry();
            return this;
        }

        Zip add(String name, String data) throws IOException {
            return add(name, data.getBytes(StandardCharsets.UTF_8), false);
        }

        byte[] finish() throws IOException {
            zip.close();
            return bytes.toByteArray();
        }
    }

    /** The two parts every OOXML package starts with: its content types and its main relationship. */
    static Zip ooxml(String mainPart, String mainContentType, String extraTypes) throws IOException {
        Zip z = new Zip();
        z.add("[Content_Types].xml", XML + "<Types xmlns=\"" + PKG_TYPES + "\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/" + mainPart + "\" ContentType=\"" + mainContentType + "\"/>" + extraTypes + "</Types>");
        z.add("_rels/.rels", XML + "<Relationships xmlns=\"" + PKG_RELS + "\"><Relationship Id=\"rId1\" Type=\"" + DOC_RELS + "/officeDocument\" Target=\"" + mainPart + "\"/></Relationships>");
        return z;
    }

    // ---------------------------------------------------------------------------------------------------------------- text formats

    static String html(boolean xhtml) {
        StringBuilder b = new StringBuilder();
        b.append(xhtml ? "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE html>\n<html xmlns=\"http://www.w3.org/1999/xhtml\">\n" : "<!DOCTYPE html>\n<html lang=\"sr\">\n");
        b.append("<head><meta charset=\"utf-8\"/><title>").append(LATIN).append("</title></head>\n<body>\n<h1>").append(LATIN).append("</h1>\n");
        for (String p : PARAGRAPHS) b.append("<p>").append(esc(p)).append("</p>\n");
        b.append("<h2>Places</h2>\n<ul><li>").append(ASCII).append("</li><li>Kraljevo</li><li>Niš</li></ul>\n");
        b.append("<table border=\"1\"><tr><th>Place</th><th>Region</th></tr><tr><td>Čačak</td><td>Moravica</td></tr><tr><td>Šabac</td><td>Mačva</td></tr></table>\n");
        b.append("<p><a href=\"#end\">To the end</a></p>\n");
        for (int i = 0; i < 40; i++) b.append("<p>").append(esc(PARAGRAPHS[i % 3])).append("</p>\n");
        b.append("<h2 id=\"end\">The end</h2>\n<p>").append(ASCII).append("</p>\n</body>\n</html>\n");
        return b.toString();
    }

    static String svg() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"400\" height=\"300\" viewBox=\"0 0 400 300\">\n"
            + "<rect x=\"10\" y=\"10\" width=\"380\" height=\"280\" fill=\"#eef3ff\" stroke=\"#3b5bdb\" stroke-width=\"4\"/>\n"
            + "<circle cx=\"90\" cy=\"200\" r=\"50\" fill=\"#f59f00\"/>\n"
            + "<text x=\"30\" y=\"70\" font-family=\"sans-serif\" font-size=\"24\" fill=\"#111\">" + LATIN + "</text>\n"
            + "<text x=\"30\" y=\"110\" font-family=\"sans-serif\" font-size=\"22\" fill=\"#111\">" + ASCII + "</text>\n</svg>\n";
    }

    static String fb2() {
        StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<FictionBook xmlns=\"http://www.gribuser.ru/xml/fictionbook/2.0\">\n<description><title-info><genre>sf</genre>"
            + "<author><nickname>Foldmark</nickname></author><book-title>" + LATIN + "</book-title><lang>sr</lang></title-info></description>\n<body>\n");
        b.append("<title><p>").append(LATIN).append("</p></title>\n");
        for (int s = 1; s <= 3; s++) {
            b.append("<section><title><p>Chapter ").append(s).append("</p></title>\n");
            for (int i = 0; i < 6; i++) b.append("<p>").append(esc(PARAGRAPHS[(s + i) % 3])).append("</p>\n");
            b.append("</section>\n");
        }
        b.append("</body>\n</FictionBook>\n");
        return b.toString();
    }

    static void epub() throws IOException {
        Zip z = new Zip();
        z.add("mimetype", "application/epub+zip".getBytes(StandardCharsets.US_ASCII), true);
        z.add("META-INF/container.xml", "<?xml version=\"1.0\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
            + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>\n");
        z.add("OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">\n"
            + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:foldmark:sample-epub</dc:identifier><dc:title>" + LATIN + "</dc:title><dc:language>sr</dc:language>"
            + "<meta property=\"dcterms:modified\">2026-11-22T00:00:00Z</meta></metadata>\n<manifest>\n"
            + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>\n<item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n"
            + "<item id=\"c1\" href=\"ch1.xhtml\" media-type=\"application/xhtml+xml\"/>\n<item id=\"c2\" href=\"ch2.xhtml\" media-type=\"application/xhtml+xml\"/>\n</manifest>\n"
            + "<spine toc=\"ncx\"><itemref idref=\"c1\"/><itemref idref=\"c2\"/></spine>\n</package>\n");
        z.add("OEBPS/nav.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head><body>"
            + "<nav epub:type=\"toc\"><ol><li><a href=\"ch1.xhtml\">Chapter 1</a></li><li><a href=\"ch2.xhtml\">Chapter 2</a></li></ol></nav></body></html>\n");
        z.add("OEBPS/toc.ncx", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head><meta name=\"dtb:uid\" content=\"urn:foldmark:sample-epub\"/></head>"
            + "<docTitle><text>" + LATIN + "</text></docTitle><navMap><navPoint id=\"n1\" playOrder=\"1\"><navLabel><text>Chapter 1</text></navLabel><content src=\"ch1.xhtml\"/></navPoint>"
            + "<navPoint id=\"n2\" playOrder=\"2\"><navLabel><text>Chapter 2</text></navLabel><content src=\"ch2.xhtml\"/></navPoint></navMap></ncx>\n");
        for (int c = 1; c <= 2; c++) {
            StringBuilder b = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>Chapter " + c + "</title></head><body>\n<h1>Chapter " + c + "</h1>\n");
            for (int i = 0; i < 14; i++) b.append("<p>").append(esc(PARAGRAPHS[(c + i) % 3])).append("</p>\n");
            b.append("</body></html>\n");
            z.add("OEBPS/ch" + c + ".xhtml", b.toString());
        }
        bytes("sample.epub", z.finish());
    }

    // ---------------------------------------------------------------------------------------------------------------- Office

    static void docx() throws IOException {
        Zip z = ooxml("word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml",
            "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>");
        z.add("word/_rels/document.xml.rels", XML + "<Relationships xmlns=\"" + PKG_RELS + "\"><Relationship Id=\"rId1\" Type=\"" + DOC_RELS + "/styles\" Target=\"styles.xml\"/></Relationships>");
        z.add("word/styles.xml", XML + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
            + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>"
            + "<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/><w:rPr><w:b/><w:sz w:val=\"36\"/></w:rPr></w:style></w:styles>");
        StringBuilder b = new StringBuilder(XML + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
        b.append("<w:p><w:pPr><w:pStyle w:val=\"Heading1\"/></w:pPr><w:r><w:t>").append(LATIN).append("</w:t></w:r></w:p>");
        for (int i = 0; i < 12; i++) b.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(esc(PARAGRAPHS[i % 3])).append("</w:t></w:r></w:p>");
        b.append("</w:body></w:document>");
        z.add("word/document.xml", b.toString());
        bytes("sample.docx", z.finish());
    }

    static void xlsx() throws IOException {
        Zip z = ooxml("xl/workbook.xml", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml",
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                + "<Override PartName=\"/xl/sharedStrings.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml\"/>");
        z.add("xl/workbook.xml", XML + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" xmlns:r=\"" + DOC_RELS + "\"><sheets><sheet name=\"Places\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
        z.add("xl/_rels/workbook.xml.rels", XML + "<Relationships xmlns=\"" + PKG_RELS + "\"><Relationship Id=\"rId1\" Type=\"" + DOC_RELS + "/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
            + "<Relationship Id=\"rId2\" Type=\"" + DOC_RELS + "/sharedStrings\" Target=\"sharedStrings.xml\"/></Relationships>");
        String[][] rows = {{"Place", "Region", "Population"}, {"Čačak", "Moravica", "73000"}, {"Šabac", "Mačva", "53000"}, {"Žabalj", "Bačka", "8800"}, {ASCII, "all", "0"}};
        List<String> shared = new ArrayList<>();
        StringBuilder sheet = new StringBuilder(XML + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.length; r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            for (int c = 0; c < 3; c++) {
                String ref = "" + (char) ('A' + c) + (r + 1);
                String v = rows[r][c];
                if (r > 0 && c == 2) sheet.append("<c r=\"").append(ref).append("\"><v>").append(v).append("</v></c>");
                else {
                    shared.add(v);
                    sheet.append("<c r=\"").append(ref).append("\" t=\"s\"><v>").append(shared.size() - 1).append("</v></c>");
                }
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");
        z.add("xl/worksheets/sheet1.xml", sheet.toString());
        StringBuilder ss = new StringBuilder(XML + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"" + shared.size() + "\" uniqueCount=\"" + shared.size() + "\">");
        for (String s : shared) ss.append("<si><t>").append(esc(s)).append("</t></si>");
        ss.append("</sst>");
        z.add("xl/sharedStrings.xml", ss.toString());
        bytes("sample.xlsx", z.finish());
    }

    static void pptx() throws IOException {
        String slideType = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml";
        Zip z = ooxml("ppt/presentation.xml", "application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml",
            "<Override PartName=\"/ppt/slides/slide1.xml\" ContentType=\"" + slideType + "\"/><Override PartName=\"/ppt/slides/slide2.xml\" ContentType=\"" + slideType + "\"/>");
        String ns = "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" xmlns:r=\"" + DOC_RELS + "\" xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\"";
        z.add("ppt/presentation.xml", XML + "<p:presentation " + ns + "><p:sldIdLst><p:sldId id=\"256\" r:id=\"rId1\"/><p:sldId id=\"257\" r:id=\"rId2\"/></p:sldIdLst><p:sldSz cx=\"9144000\" cy=\"6858000\"/></p:presentation>");
        z.add("ppt/_rels/presentation.xml.rels", XML + "<Relationships xmlns=\"" + PKG_RELS + "\"><Relationship Id=\"rId1\" Type=\"" + DOC_RELS + "/slide\" Target=\"slides/slide1.xml\"/>"
            + "<Relationship Id=\"rId2\" Type=\"" + DOC_RELS + "/slide\" Target=\"slides/slide2.xml\"/></Relationships>");
        String[][] slides = {{LATIN, "Slide one"}, {ASCII, "Slide two"}};
        for (int s = 0; s < 2; s++) {
            z.add("ppt/slides/slide" + (s + 1) + ".xml", XML + "<p:sld " + ns + "><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/>"
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Title\"/><p:cNvSpPr/><p:nvPr><p:ph type=\"title\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:p><a:r><a:t>" + esc(slides[s][0]) + "</a:t></a:r></a:p></p:txBody></p:sp>"
                + "<p:sp><p:nvSpPr><p:cNvPr id=\"3\" name=\"Body\"/><p:cNvSpPr/><p:nvPr><p:ph idx=\"1\"/></p:nvPr></p:nvSpPr><p:spPr/><p:txBody><a:bodyPr/><a:p><a:r><a:t>" + slides[s][1] + "</a:t></a:r></a:p></p:txBody></p:sp>"
                + "</p:spTree></p:cSld></p:sld>");
        }
        bytes("sample.pptx", z.finish());
    }

    static void hwpx() throws IOException {
        Zip z = new Zip();
        z.add("mimetype", "application/hwp+zip".getBytes(StandardCharsets.US_ASCII), true);
        z.add("version.xml", XML + "<hv:HCFVersion xmlns:hv=\"http://www.hancom.co.kr/hwpml/2011/version\" tagetApplication=\"WORDPROCESSOR\" major=\"5\" minor=\"1\" micro=\"0\" buildNumber=\"0\" os=\"1\" xmlVersion=\"1.2\" application=\"Foldmark sample\" appVersion=\"1\"/>");
        z.add("META-INF/container.xml", XML + "<ocf:container xmlns:ocf=\"urn:oasis:names:tc:opendocument:xmlns:container\" xmlns:hpf=\"http://www.hancom.co.kr/schema/2011/hpf\"><ocf:rootfiles>"
            + "<ocf:rootfile full-path=\"Contents/content.hpf\" media-type=\"application/hwpml-package+xml\"/></ocf:rootfiles></ocf:container>");
        z.add("Contents/content.hpf", XML + "<opf:package xmlns:opf=\"http://www.idpf.org/2007/opf/\" version=\"\" unique-identifier=\"\" id=\"\"><opf:metadata><opf:title>" + LATIN + "</opf:title><opf:language>ko</opf:language></opf:metadata>"
            + "<opf:manifest><opf:item id=\"header\" href=\"Contents/header.xml\" media-type=\"application/xml\"/><opf:item id=\"section0\" href=\"Contents/section0.xml\" media-type=\"application/xml\"/></opf:manifest>"
            + "<opf:spine><opf:itemref idref=\"header\" linear=\"yes\"/><opf:itemref idref=\"section0\" linear=\"yes\"/></opf:spine></opf:package>");
        z.add("Contents/header.xml", XML + "<hh:head xmlns:hh=\"http://www.hancom.co.kr/hwpml/2011/head\" version=\"1.2\" secCnt=\"1\"><hh:refList/></hh:head>");
        StringBuilder b = new StringBuilder(XML + "<hs:sec xmlns:hs=\"http://www.hancom.co.kr/hwpml/2011/section\" xmlns:hp=\"http://www.hancom.co.kr/hwpml/2011/paragraph\">");
        for (int i = 0; i < 6; i++) b.append("<hp:p id=\"").append(i).append("\" paraPrIDRef=\"0\" styleIDRef=\"0\"><hp:run charPrIDRef=\"0\"><hp:t>").append(esc(PARAGRAPHS[i % 3])).append("</hp:t></hp:run></hp:p>");
        b.append("</hs:sec>");
        z.add("Contents/section0.xml", b.toString());
        bytes("sample.hwpx", z.finish());
    }

    // ---------------------------------------------------------------------------------------------------------------- XPS

    static void xps() throws IOException {
        Zip z = new Zip();
        z.add("[Content_Types].xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<Types xmlns=\"" + PKG_TYPES + "\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
            + "<Default Extension=\"fdseq\" ContentType=\"application/vnd.ms-package.xps-fixeddocumentsequence+xml\"/><Default Extension=\"fdoc\" ContentType=\"application/vnd.ms-package.xps-fixeddocument+xml\"/>"
            + "<Default Extension=\"fpage\" ContentType=\"application/vnd.ms-package.xps-fixedpage+xml\"/></Types>");
        z.add("_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<Relationships xmlns=\"" + PKG_RELS + "\"><Relationship Id=\"R0\" "
            + "Type=\"http://schemas.microsoft.com/xps/2005/06/fixedrepresentation\" Target=\"/FixedDocumentSequence.fdseq\"/></Relationships>");
        z.add("FixedDocumentSequence.fdseq", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<FixedDocumentSequence xmlns=\"http://schemas.microsoft.com/xps/2005/06\"><DocumentReference Source=\"/Documents/1/FixedDocument.fdoc\"/></FixedDocumentSequence>");
        z.add("Documents/1/FixedDocument.fdoc", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<FixedDocument xmlns=\"http://schemas.microsoft.com/xps/2005/06\"><PageContent Source=\"Pages/1.fpage\"/></FixedDocument>");
        z.add("Documents/1/Pages/1.fpage", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<FixedPage xmlns=\"http://schemas.microsoft.com/xps/2005/06\" Width=\"816\" Height=\"1056\" xml:lang=\"en-US\">"
            + "<Path Data=\"M 48,48 L 768,48 L 768,200 L 48,200 Z\" Fill=\"#FFEEF3FF\" Stroke=\"#FF3B5BDB\" StrokeThickness=\"3\"/>"
            + "<Glyphs OriginX=\"64\" OriginY=\"100\" FontRenderingEmSize=\"32\" FontUri=\"/Resources/Arial.ttf\" UnicodeString=\"" + ASCII + "\" Fill=\"#FF111111\"/>"
            + "<Glyphs OriginX=\"64\" OriginY=\"150\" FontRenderingEmSize=\"24\" FontUri=\"/Resources/Arial.ttf\" UnicodeString=\"Kraljevo Kragujevac Nis Novi Sad Subotica\" Fill=\"#FF111111\"/></FixedPage>");
        bytes("sample.xps", z.finish());
    }

    // ---------------------------------------------------------------------------------------------------------------- images

    static BufferedImage picture(int w, int h, int variant) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        Color[] bars = {new Color(0x3b5bdb), new Color(0xf59f00), new Color(0x2f9e44), new Color(0xe03131)};
        for (int i = 0; i < 4; i++) {
            g.setColor(bars[(i + variant) % 4]);
            g.fillRect(i * w / 4, h * 2 / 3, w / 4, h / 3);
        }
        g.setColor(Color.BLACK);
        g.setFont(new Font("Dialog", Font.BOLD, Math.max(12, h / 9)));
        g.drawString(variant == 0 ? "Čačak Ćuprija" : "Šabac Žabalj", w / 16, h / 4);
        g.setFont(new Font("Dialog", Font.PLAIN, Math.max(10, h / 12)));
        g.drawString("Đurđevdan", w / 16, h / 2);
        g.dispose();
        return img;
    }

    static void images() throws Exception {
        BufferedImage img = picture(160, 96, 0);
        ImageIO.write(img, "png", new File(out, "sample.png"));
        ImageIO.write(img, "bmp", new File(out, "sample.bmp"));
        ImageIO.write(img, "jpg", new File(out, "sample.jpg"));
        BufferedImage idx = new BufferedImage(160, 96, BufferedImage.TYPE_BYTE_INDEXED);
        Graphics2D gi = idx.createGraphics();
        gi.drawImage(img, 0, 0, null);
        gi.dispose();
        ImageIO.write(idx, "gif", new File(out, "sample.gif"));
        tiff(picture(96, 64, 0), picture(96, 64, 1));
        psd(img);
        pnm(img);
    }

    /** A TIFF with two pages (F-98: every page), uncompressed RGB, little-endian, one strip per page, written by hand (the JDK's writer made it nine times larger). */
    static void tiff(BufferedImage a, BufferedImage b) throws IOException {
        BufferedImage[] pages = {a, b};
        int w = a.getWidth(), h = a.getHeight(), strip = w * h * 3;
        int entries = 9, ifdSize = 2 + entries * 12 + 4;
        int bpsAt = 8 + 2 * (ifdSize);
        int pixelsAt = bpsAt + 6;
        ByteBuffer t = ByteBuffer.allocate(pixelsAt + 2 * strip).order(ByteOrder.LITTLE_ENDIAN);
        t.put((byte) 'I').put((byte) 'I').putShort((short) 42).putInt(8);
        for (int p = 0; p < 2; p++) {
            t.putShort((short) entries);
            entry(t, 256, 4, w);
            entry(t, 257, 4, h);
            entry(t, 258, 3, 0).putInt(t.position() - 4, bpsAt); // BitsPerSample: three shorts, at bpsAt (the entry's count is 3)
            t.putInt(t.position() - 8, 3);
            entry(t, 259, 3, 1); // no compression
            entry(t, 262, 3, 2); // RGB
            entry(t, 273, 4, pixelsAt + p * strip); // StripOffsets
            entry(t, 277, 3, 3); // SamplesPerPixel
            entry(t, 278, 4, h); // RowsPerStrip
            entry(t, 279, 4, strip); // StripByteCounts
            t.putInt(p == 0 ? 8 + ifdSize : 0); // the next IFD
        }
        t.putShort((short) 8).putShort((short) 8).putShort((short) 8);
        for (BufferedImage page : pages) for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int rgb = page.getRGB(x, y);
            t.put((byte) (rgb >> 16)).put((byte) (rgb >> 8)).put((byte) rgb);
        }
        bytes("sample.tiff", t.array());
    }

    /** One IFD entry with a single value (type 3 = short, 4 = long); returns the buffer. */
    static ByteBuffer entry(ByteBuffer t, int tag, int type, int value) {
        t.putShort((short) tag).putShort((short) type).putInt(1);
        if (type == 3) t.putShort((short) value).putShort((short) 0);
        else t.putInt(value);
        return t;
    }

    /** A Photoshop file, uncompressed RGB. */
    static void psd(BufferedImage img) throws IOException {
        int w = img.getWidth(), h = img.getHeight();
        ByteBuffer b = ByteBuffer.allocate(26 + 4 + 4 + 4 + 2 + 3 * w * h).order(ByteOrder.BIG_ENDIAN);
        b.put("8BPS".getBytes(StandardCharsets.US_ASCII)).putShort((short) 1).put(new byte[6]).putShort((short) 3).putInt(h).putInt(w).putShort((short) 8).putShort((short) 3);
        b.putInt(0).putInt(0).putInt(0).putShort((short) 0);
        for (int c = 0; c < 3; c++) for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) b.put((byte) ((img.getRGB(x, y) >> (16 - 8 * c)) & 0xFF));
        bytes("sample.psd", b.array());
    }

    static void pnm(BufferedImage img) throws IOException {
        int w = img.getWidth(), h = img.getHeight();
        int[] grey = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int rgb = img.getRGB(x, y);
            grey[y * w + x] = (int) (0.299 * ((rgb >> 16) & 255) + 0.587 * ((rgb >> 8) & 255) + 0.114 * (rgb & 255));
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        // PBM (P4: bits, 1 is black)
        o.write(("P4\n" + w + " " + h + "\n").getBytes(StandardCharsets.US_ASCII));
        for (int y = 0; y < h; y++) {
            for (int x0 = 0; x0 < w; x0 += 8) {
                int v = 0;
                for (int k = 0; k < 8; k++) v = (v << 1) | ((x0 + k < w && grey[y * w + x0 + k] < 128) ? 1 : 0);
                o.write(v);
            }
        }
        bytes("sample.pbm", o.toByteArray());
        o.reset();
        o.write(("P5\n" + w + " " + h + "\n255\n").getBytes(StandardCharsets.US_ASCII));
        for (int g : grey) o.write(g);
        bytes("sample.pgm", o.toByteArray());
        o.reset();
        o.write(("P6\n" + w + " " + h + "\n255\n").getBytes(StandardCharsets.US_ASCII));
        writeRgb(o, img);
        bytes("sample.ppm", o.toByteArray());
        // from here on the small picture (96 by 64): the ASCII, PAM and float forms are large per pixel
        img = picture(96, 64, 0);
        w = img.getWidth();
        h = img.getHeight();
        StringBuilder a = new StringBuilder("P3\n# Foldmark sample\n" + w + " " + h + "\n255\n");
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = img.getRGB(x, y);
                a.append((rgb >> 16) & 255).append(' ').append((rgb >> 8) & 255).append(' ').append(rgb & 255).append(x % 8 == 7 ? "\n" : " ");
            }
            a.append('\n');
        }
        text("sample.pnm", a.toString());
        o.reset();
        o.write(("P7\nWIDTH " + w + "\nHEIGHT " + h + "\nDEPTH 3\nMAXVAL 255\nTUPLTYPE RGB\nENDHDR\n").getBytes(StandardCharsets.US_ASCII));
        writeRgb(o, img);
        bytes("sample.pam", o.toByteArray());

        ByteBuffer f = ByteBuffer.allocate(3 * 4 * w * h).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = h - 1; y >= 0; y--) for (int x = 0; x < w; x++) {
            int rgb = img.getRGB(x, y);
            f.putFloat(((rgb >> 16) & 255) / 255f).putFloat(((rgb >> 8) & 255) / 255f).putFloat((rgb & 255) / 255f);
        }
        o.reset();
        o.write(("PF\n" + w + " " + h + "\n-1.0\n").getBytes(StandardCharsets.US_ASCII));
        o.write(f.array());
        bytes("sample.pfm", o.toByteArray());
    }

    static void writeRgb(ByteArrayOutputStream o, BufferedImage img) {
        for (int y = 0; y < img.getHeight(); y++) for (int x = 0; x < img.getWidth(); x++) {
            int rgb = img.getRGB(x, y);
            o.write((rgb >> 16) & 255);
            o.write((rgb >> 8) & 255);
            o.write(rgb & 255);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------- comic archives

    static byte[] png(BufferedImage img) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(img, "png", o);
        return o.toByteArray();
    }

    static void cbz() throws IOException {
        Zip z = new Zip();
        z.add("page-01.png", png(picture(320, 192, 0)), false);
        z.add("page-02.png", png(picture(320, 192, 1)), false);
        bytes("sample.cbz", z.finish());
    }

    /** A tar archive (ustar) with the two pages, made by hand. */
    static void cbt() throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        String[] names = {"page-01.png", "page-02.png"};
        for (int i = 0; i < 2; i++) {
            byte[] data = png(picture(320, 192, i));
            byte[] h = new byte[512];
            put(h, 0, names[i]);
            put(h, 100, "0000644\0");
            put(h, 108, "0000000\0");
            put(h, 116, "0000000\0");
            put(h, 124, String.format("%011o\0", data.length));
            put(h, 136, "14000000000\0");
            for (int k = 148; k < 156; k++) h[k] = ' ';
            h[156] = '0';
            put(h, 257, "ustar\0");
            put(h, 263, "00");
            long sum = 0;
            for (byte x : h) sum += x & 0xFF;
            put(h, 148, String.format("%06o\0 ", sum));
            o.write(h);
            o.write(data);
            o.write(new byte[(512 - data.length % 512) % 512]);
        }
        o.write(new byte[1024]);
        bytes("sample.cbt", o.toByteArray());
    }

    static void put(byte[] to, int at, String s) {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(b, 0, to, at, b.length);
    }

    // ---------------------------------------------------------------------------------------------------------------- MOBI

    /** A minimal MOBI book (PalmDB + PalmDOC header + MOBI header, no compression, the text is HTML in UTF-8), made by hand. */
    static void mobi() throws IOException {
        StringBuilder t = new StringBuilder("<html><head><title>" + LATIN + "</title></head><body><h1>" + LATIN + "</h1>");
        for (int i = 0; i < 30; i++) t.append("<p>").append(esc(PARAGRAPHS[i % 3])).append("</p>");
        t.append("</body></html>");
        byte[] text = t.toString().getBytes(StandardCharsets.UTF_8);
        int recordSize = 4096;
        int textRecords = (text.length + recordSize - 1) / recordSize;
        byte[] titleBytes = "Foldmark sample".getBytes(StandardCharsets.UTF_8);
        int mobiLen = 232;
        ByteBuffer r0 = ByteBuffer.allocate(16 + mobiLen + titleBytes.length + 2).order(ByteOrder.BIG_ENDIAN);
        r0.putShort((short) 1).putShort((short) 0).putInt(text.length).putShort((short) textRecords).putShort((short) recordSize).putShort((short) 0).putShort((short) 0);
        byte[] m = new byte[mobiLen];
        ByteBuffer mb = ByteBuffer.wrap(m).order(ByteOrder.BIG_ENDIAN);
        put(m, 0, "MOBI");
        mb.putInt(4, mobiLen).putInt(8, 2).putInt(12, 65001).putInt(16, 0x12345678).putInt(20, 6);
        for (int k = 24; k < 64; k += 4) mb.putInt(k, 0xFFFFFFFF);
        mb.putInt(64, textRecords + 1);
        mb.putInt(68, 16 + mobiLen);
        mb.putInt(72, titleBytes.length);
        mb.putInt(76, 0x0409);
        mb.putInt(88, 6);
        mb.putInt(92, textRecords + 1);
        mb.putInt(128, 0);
        mb.putInt(164, 0xFFFFFFFF);
        mb.putInt(176, 0xFFFFFFFF);
        mb.putInt(184, 0xFFFFFFFF);
        mb.putInt(188, 0xFFFFFFFF);
        r0.put(m).put(titleBytes).putShort((short) 0);
        int records = 1 + textRecords;
        ByteBuffer head = ByteBuffer.allocate(78 + records * 8 + 2).order(ByteOrder.BIG_ENDIAN);
        byte[] name = new byte[32];
        put(name, 0, "Foldmark_sample");
        head.put(name).putShort((short) 0).putShort((short) 0).putInt((int) 3_800_000_000L).putInt((int) 3_800_000_000L).putInt(0).putInt(0).putInt(0).putInt(0);
        head.put("BOOK".getBytes(StandardCharsets.US_ASCII)).put("MOBI".getBytes(StandardCharsets.US_ASCII)).putInt(2 * records - 1).putInt(0).putShort((short) records);
        int offset = 78 + records * 8 + 2;
        head.putInt(offset).put((byte) 0).put(new byte[]{0, 0, 0});
        offset += r0.capacity();
        for (int i = 0; i < textRecords; i++) {
            int len = Math.min(recordSize, text.length - i * recordSize);
            head.putInt(offset).put((byte) 0).put(new byte[]{0, 0, (byte) (i + 1)});
            offset += len;
        }
        head.putShort((short) 0);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(head.array());
        o.write(r0.array());
        o.write(text);
        bytes("sample.mobi", o.toByteArray());
    }

    // ---------------------------------------------------------------------------------------------------------------- the font check

    /** The lines of the font check: Serbian Latin and Cyrillic, Greek, and scripts the built-in fonts probably lack (place names). */
    static final String[][] LINES = {
        {"Serbian Latin", "Čačak Ćuprija Đurđevdan Šabac Žabalj"},
        {"Serbian Cyrillic", "Чачак Ћуприја Ђурђевдан Шабац Жабаљ"},
        {"Greek", "Αθήνα Θεσσαλονίκη Πάτρα Ηράκλειο Κόρινθος"},
        {"Armenian", "Երևան Գյումրի Վանաձոր"},
        {"Georgian", "თბილისი ბათუმი ქუთაისი"},
        {"Hebrew", "ירושלים תל אביב חיפה"},
        {"Arabic", "القاهرة الإسكندرية الجيزة"},
        {"Devanagari", "दिल्ली मुंबई जयपुर"},
        {"Thai", "กรุงเทพมหานคร เชียงใหม่ ภูเก็ต"},
        {"Japanese", "東京 京都 大阪 札幌"},
        {"Korean", "서울 부산 대구 인천"},
        {"Chinese", "北京 上海 广州 成都"},
    };

    /** The font-check samples: the same lines as HTML, plain text, Markdown and Word. */
    static void fontCheck() throws IOException {
        StringBuilder h = new StringBuilder("<!DOCTYPE html>\n<html><head><meta charset=\"utf-8\"/><title>Font check</title></head><body>\n<h1>Font check: place names</h1>\n");
        StringBuilder t = new StringBuilder("Font check: place names\n\n");
        StringBuilder md = new StringBuilder("# Font check: place names\n\n");
        StringBuilder w = new StringBuilder();
        for (String[] l : LINES) {
            h.append("<h3>").append(l[0]).append("</h3>\n<p>").append(l[1]).append("</p>\n");
            t.append(l[0]).append(": ").append(l[1]).append("\n\n");
            md.append("### ").append(l[0]).append("\n\n").append(l[1]).append("\n\n");
            w.append("<w:p><w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">").append(l[0]).append("</w:t></w:r></w:p><w:p><w:r><w:t>").append(esc(l[1])).append("</w:t></w:r></w:p>");
        }
        h.append("</body></html>\n");
        text("fontcheck.html", h.toString());
        text("fontcheck.txt", t.toString());
        text("fontcheck.md", md.toString());
        Zip z = ooxml("word/document.xml", "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", "");
        z.add("word/_rels/document.xml.rels", XML + "<Relationships xmlns=\"" + PKG_RELS + "\"/>");
        z.add("word/document.xml", XML + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>" + w + "</w:body></w:document>");
        bytes("fontcheck.docx", z.finish());
    }

    // ---------------------------------------------------------------------------------------------------------------- JBIG2 and JPEG 2000 codestream

    private static final int[] QE = {
        0x5601, 0x3401, 0x1801, 0x0AC1, 0x0521, 0x0221, 0x5601, 0x5401, 0x4801, 0x3801, 0x3001, 0x2401, 0x1C01, 0x1601, 0x5601, 0x5401,
        0x5101, 0x4801, 0x3801, 0x3401, 0x3001, 0x2801, 0x2401, 0x2201, 0x1C01, 0x1801, 0x1601, 0x1401, 0x1201, 0x1101, 0x0AC1, 0x09C1,
        0x08A1, 0x0521, 0x0441, 0x02A1, 0x0221, 0x0141, 0x0111, 0x0085, 0x0049, 0x0025, 0x0015, 0x0009, 0x0005, 0x0001, 0x5601};
    private static final int[] NMPS = {
        1, 2, 3, 4, 5, 38, 7, 8, 9, 10, 11, 12, 13, 29, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 45, 46};
    private static final int[] NLPS = {
        1, 6, 9, 12, 29, 33, 6, 14, 14, 14, 17, 18, 20, 21, 14, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40, 41, 42, 43, 46};
    private static final int[] SWITCH = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1};

    /** The MQ arithmetic encoder of JBIG2 and JPEG 2000 (T.88 Annex E, JPEG 2000 Annex C), one context per neighbourhood. */
    static class Mq {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final int[] index = new int[1 << 16];
        final int[] mps = new int[1 << 16];
        long a = 0x8000, c = 0;
        int ct = 12, b = -1; // b: the byte last written (-1: none yet)

        void encode(int bit, int cx) {
            int q = QE[index[cx]];
            if (bit == mps[cx]) {
                a -= q;
                if ((a & 0x8000) == 0) {
                    if (a < q) a = q;
                    else c += q;
                    index[cx] = NMPS[index[cx]];
                    renorm();
                } else {
                    c += q;
                }
            } else {
                a -= q;
                if (a < q) c += q;
                else a = q;
                if (index[cx] < SWITCH.length && SWITCH[index[cx]] == 1) mps[cx] = 1 - mps[cx];
                index[cx] = NLPS[index[cx]];
                renorm();
            }
        }

        void renorm() {
            do {
                a <<= 1;
                c <<= 1;
                ct--;
                if (ct == 0) byteOut();
            } while ((a & 0x8000) == 0);
        }

        void emit() {
            if (b >= 0) out.write(b);
        }

        void byteOut() {
            if (b == 0xFF) {
                emit();
                b = (int) (c >> 20);
                c &= 0xFFFFF;
                ct = 7;
            } else if (c < 0x8000000L) {
                emit();
                b = (int) (c >> 19);
                c &= 0x7FFFF;
                ct = 8;
            } else {
                b++;
                if (b == 0xFF) {
                    c &= 0x7FFFFFFL;
                    emit();
                    b = (int) (c >> 20);
                    c &= 0xFFFFF;
                    ct = 7;
                } else {
                    emit();
                    b = (int) (c >> 19);
                    c &= 0x7FFFF;
                    ct = 8;
                }
            }
        }

        byte[] flush() {
            long temp = c + a;
            c |= 0xFFFF;
            if (c >= temp) c -= 0x8000;
            c <<= ct;
            byteOut();
            c <<= ct;
            byteOut();
            emit();
            if (b != 0xFF) out.write(0xFF);
            out.write(0xAC);
            return out.toByteArray();
        }
    }

    /** A JBIG2 file (sequential organisation): the picture as a black-and-white page, one generic region with arithmetic coding, template 0. Made by hand. */
    static void jbig2(BufferedImage img) throws IOException {
        int w = img.getWidth(), h = img.getHeight();
        int[][] px = new int[h][w];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int rgb = img.getRGB(x, y);
            px[y][x] = ((int) (0.299 * ((rgb >> 16) & 255) + 0.587 * ((rgb >> 8) & 255) + 0.114 * (rgb & 255))) < 128 ? 1 : 0;
        }
        Mq mq = new Mq();
        // the 16 neighbours of template 0 with the nominal adaptive pixels: row -2: x-2..x+2; row -1: x-3..x+3; row 0: x-4..x-1 (as {row offset, column offset})
        int[][] around = {{-2, -1}, {-2, 0}, {-2, 1}, {-2, -2}, {-2, 2}, {-1, -2}, {-1, -1}, {-1, 0}, {-1, 1}, {-1, 2}, {-1, -3}, {-1, 3}, {0, -1}, {0, -2}, {0, -3}, {0, -4}};
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int cx = 0;
            for (int[] d : around) {
                int yy = y + d[0], xx = x + d[1];
                int v = (yy >= 0 && xx >= 0 && xx < w) ? px[yy][xx] : 0;
                cx = (cx << 1) | v;
            }
            mq.encode(px[y][x], cx);
        }
        byte[] data = mq.flush();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(new byte[]{(byte) 0x97, 0x4A, 0x42, 0x32, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0, 0, 0, 1});
        // segment 0: page information (type 48), 19 bytes
        ByteBuffer s0 = ByteBuffer.allocate(19).order(ByteOrder.BIG_ENDIAN);
        s0.putInt(w).putInt(h).putInt(0).putInt(0).put((byte) 0).putShort((short) 0);
        segment(o, 0, 48, 1, s0.array());
        // segment 1: immediate generic region (type 38): region info (17), flags (1), four adaptive pixels (8), the data
        ByteBuffer s1 = ByteBuffer.allocate(17 + 1 + 8 + data.length).order(ByteOrder.BIG_ENDIAN);
        s1.putInt(w).putInt(h).putInt(0).putInt(0).put((byte) 0); // combination operator OR
        s1.put((byte) 0); // arithmetic coding, template 0, no typical prediction
        s1.put(new byte[]{3, (byte) 0xFF, (byte) 0xFD, (byte) 0xFF, 2, (byte) 0xFE, (byte) 0xFE, (byte) 0xFE});
        s1.put(data);
        segment(o, 1, 38, 1, s1.array());
        segment(o, 2, 49, 1, new byte[0]); // end of page
        bytes("sample.jb2", o.toByteArray());
    }

    static void segment(ByteArrayOutputStream o, int number, int type, int page, byte[] data) throws IOException {
        ByteBuffer h = ByteBuffer.allocate(11).order(ByteOrder.BIG_ENDIAN);
        h.putInt(number).put((byte) type).put((byte) 0).put((byte) page).putInt(data.length);
        o.write(h.array());
        o.write(data);
    }

    /**
     * MuPDF's JPEG 2000 writer (on the phone, OtherSampleMakerInstrumentedTest) writes a raw codestream. If it is in `from-phone/` as `sample.raw-j2k` (with `sample.pkm`, copied as it is), it is the `.j2k` sample, and wrapped
     * in the boxes of the JP2 file format (signature, file type, header, codestream) it is the `.jp2` sample.
     */
    static void j2k() throws IOException {
        File raw = new File("from-phone/sample.raw-j2k");
        Files.copy(new File("from-phone/sample.pkm").toPath(), new File(out, "sample.pkm").toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (!raw.exists()) return;
        byte[] cs = Files.readAllBytes(raw.toPath());
        bytes("sample.j2k", cs);
        ByteBuffer s = ByteBuffer.wrap(cs).order(ByteOrder.BIG_ENDIAN);
        int width = s.getInt(8), height = s.getInt(12), components = s.getShort(40);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteBuffer sig = ByteBuffer.allocate(12 + 20 + 45).order(ByteOrder.BIG_ENDIAN);
        sig.putInt(12).put("jP  ".getBytes(StandardCharsets.US_ASCII)).putInt(0x0D0A870A);
        sig.putInt(20).put("ftyp".getBytes(StandardCharsets.US_ASCII)).put("jp2 ".getBytes(StandardCharsets.US_ASCII)).putInt(0).put("jp2 ".getBytes(StandardCharsets.US_ASCII));
        sig.putInt(45).put("jp2h".getBytes(StandardCharsets.US_ASCII));
        sig.putInt(22).put("ihdr".getBytes(StandardCharsets.US_ASCII)).putInt(height).putInt(width).putShort((short) components).put((byte) 7).put((byte) 7).put((byte) 0).put((byte) 0);
        sig.putInt(15).put("colr".getBytes(StandardCharsets.US_ASCII)).put((byte) 1).put((byte) 0).put((byte) 0).putInt(components == 1 ? 17 : 16);
        o.write(sig.array());
        o.write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putInt(8 + cs.length).put("jp2c".getBytes(StandardCharsets.US_ASCII)).array());
        o.write(cs);
        bytes("sample.jp2", o.toByteArray());
    }
}
