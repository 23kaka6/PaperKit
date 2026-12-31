package com.torchv.documentintelligence.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

final class PdfFonts {
    private final PDDocument pdf;
    private PDFont font;
    private final java.util.Map<String,PDFont> faces = new java.util.HashMap<>();
    PdfFonts(PDDocument pdf) { this.pdf = pdf; }

    private PDFont font() throws IOException {
        if (font == null) {
            for (String path : List.of(System.getenv().getOrDefault("DOCUMENT_FONT",""),
                    "C:/Windows/Fonts/simhei.ttf", "C:/Windows/Fonts/Deng.ttf",
                    "/usr/share/fonts/truetype/droid/DroidSansFallbackFull.ttf",
                    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf")) {
                if (!path.isBlank() && Files.isRegularFile(Path.of(path))) {
                    font = PDType0Font.load(pdf, Path.of(path).toFile());
                    break;
                }
            }
            if (font == null) font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        }
        return font;
    }

    String printable(String input) throws IOException {
        var value = new StringBuilder();
        for (int cp : input.codePoints().toArray()) {
            String glyph = Character.isISOControl(cp) ? " " : Character.toString(cp);
            try {
                font().getStringWidth(glyph);
                value.append(glyph);
            } catch (IllegalArgumentException ex) {
                if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)
                    throw new IllegalArgumentException("请通过 DOCUMENT_FONT 指定包含所需汉字的 TTF 字体");
                value.append('?');
            }
        }
        return value.toString();
    }

    float width(String value,float size) throws IOException { return font().getStringWidth(value)*size/1000; }

    private PDFont face(String source) throws IOException {
        String family = String.valueOf(source).toLowerCase(java.util.Locale.ROOT);
        boolean bold=family.contains("bold"), italic=family.contains("italic") || family.contains("oblique");
        String face=(family.contains("times")?"times":family.contains("courier")?"cour":"arial")
                +(bold?(italic?"bi":"bd"):(italic?"i":""));
        if(faces.containsKey(face))return faces.get(face);
        Path file=Path.of("C:/Windows/Fonts",face+".ttf");
        if (Files.isRegularFile(file)) {
            if(!faces.containsKey(face))faces.put(face,PDType0Font.load(pdf,file.toFile()));
            return faces.get(face);
        }
        return font();
    }

    PDFont glyph(String source,int cp) throws IOException {
        var chosen=cp<0x2e80?face(source):font();
        try {chosen.getStringWidth(Character.toString(cp));return chosen;}
        catch(IllegalArgumentException missing){
            try{font().getStringWidth(Character.toString(cp));return font();}
            catch(IllegalArgumentException e){throw new IllegalArgumentException("当前字体无法显示字符 "+Character.toString(cp));}
        }
    }

    void fit(PDPageContentStream c, String value, String source, float x, float y, float size, float width, boolean center) throws IOException {
        PDFont chosen=value.codePoints().allMatch(cpt -> cpt<0x2e80)?face(source):font();
        float length;
        try { length=chosen.getStringWidth(value)*size/1000; }
        catch(IllegalArgumentException e) {
            chosen=font();
            try { length=chosen.getStringWidth(value)*size/1000; }
            catch(IllegalArgumentException missing) {throw new IllegalArgumentException("本机字体不支持输入的字符，请更换字体或文字");}
        }
        float scale=length>width?width/length:1;
        if(center && length<width)x+=(width-length)/2;
        PdfPages.check(scale>=.55f,"文字超出原位置，请缩短内容或改用添加文字");
        c.beginText();
        c.setFont(chosen,size);
        c.setHorizontalScaling(100*scale);
        c.newLineAtOffset(x,y);
        c.showText(value);
        c.endText();
    }

    void text(PDPageContentStream c, String value, float x, float y, float size) throws IOException {
        String printable = printable(value);
        c.beginText();
        c.setFont(font(),size);
        c.newLineAtOffset(x,y);
        c.showText(printable);
        c.endText();
    }
}
