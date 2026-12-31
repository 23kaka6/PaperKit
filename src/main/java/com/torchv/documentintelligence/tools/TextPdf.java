package com.torchv.documentintelligence.tools;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Portable text/Markdown renderer. Does not resolve URLs or load embedded HTML. */
public final class TextPdf {
    private final PDDocument pdf;
    private final PdfFonts fonts;
    private PDPageContentStream canvas;
    private float y;
    private static final Color INK = new Color(31,42,64);
    private static final Color BLUE = new Color(38,85,178);
    private TextPdf(PDDocument pdf) { this.pdf = pdf; fonts=new PdfFonts(pdf); }

    public static byte[] render(String input) throws IOException {
        PdfPages.check(input.length()<=1_000_000,"文字过多，请拆分后导出");
        try(var pdf=new PDDocument()) {
            var layout=new TextPdf(pdf);
            try {
                layout.page();
                layout.write(input);
            } finally {
                if(layout.canvas!=null) layout.canvas.close();
            }
            return PdfPages.save(pdf);
        }
    }

    private void page() throws IOException {
        PdfPages.check(pdf.getNumberOfPages()<1000,"PDF 页数过多");
        if(canvas!=null) canvas.close();
        var p=new PDPage(PDRectangle.A4);
        pdf.addPage(p);
        canvas=new PDPageContentStream(pdf,p);
        y=782;
    }

    private List<String> wrap(String s, float width,float size) throws IOException {
        var lines=new ArrayList<String>();
        var current=new StringBuilder();
        float w=0;
        for (int cp:fonts.printable(s).codePoints().toArray()) {
            String g=Character.toString(cp);
            float cw=fonts.width(g,size);
            if(w+cw>width && !current.isEmpty()) {
                lines.add(current.toString());
                current.setLength(0);w=0;
            }
            current.append(g);w+=cw;
        }
        lines.add(current.toString());
        return lines;
    }

    private void write(String input) throws IOException {
        String[] lines=input.split("\\R");
        boolean code=false;
        for(int i=0;i<lines.length;i++) {
            String line=lines[i].stripTrailing();
            if(line.startsWith("\u0060\u0060\u0060")) {code=!code;continue;}
            if(line.isBlank()) { y-=8; continue; }
            if(!code && line.strip().startsWith("|") && line.strip().endsWith("|")) {
                var text=new StringBuilder(line.strip());
                while(i+1<lines.length && lines[i+1].strip().startsWith("|")) text.append('\n').append(lines[++i].strip());
                table(DocumentExports.rows(text.toString()));
                continue;
            }
            int level=0;
            if(!code && line.matches("^#{1,6}\\s+.*")) {
                level=line.indexOf(' ');
                line=line.replaceFirst("^#+\\s+","");
            }
            if(!code) line=line.replaceAll("!?\\[([^]]+)]\\([^)]*\\)","$1")
                    .replace("**","").replace("\u0060","").replaceFirst("^[-*+•]\\s+","-  ");
            float size=level==1?24:level==2?18:level>0?15:code?10:11.5f;
            if(level>0) y-=8;
            for(String part:wrap(line,483,size)) {
                if(y<55+size*1.6) page();
                canvas.setNonStrokingColor(level>0?BLUE:INK);
                fonts.text(canvas,part,56,y-size,size);
                y-=size*1.55f;
            }
            y+=level>0?-7:-2;
        }
    }

    private void table(List<String[]> rows) throws IOException {
        if(rows.isEmpty()) return;
        int cols=rows.stream().mapToInt(r->r.length).max().orElse(1);
        PdfPages.check(cols<=32,"表格列数过多，请拆分表格");
        float width=483f/cols, size=Math.min(10,width/2);
        for(int r=0;r<rows.size();r++){
            var cells=new ArrayList<List<String>>();
            int n=1;
            for(String cell:rows.get(r)){
                var parts=wrap(cell,width-8,size);
                n=Math.max(n,parts.size());
                cells.add(parts);
            }
            for(int start=0;start<n;start+=45){
                int length=Math.min(45,n-start);
                float h=length*14+10;
                if(y-h<55) page();
                for(int col=0;col<cols;col++) {
                    float x=56+col*width;
                    canvas.setNonStrokingColor(r==0?new Color(222,234,255):Color.WHITE);
                    canvas.setStrokingColor(new Color(204,214,230));
                    canvas.setLineWidth(.5f);
                    canvas.addRect(x,y-h,width,h);
                    canvas.fillAndStroke();
                    canvas.setNonStrokingColor(INK);
                    if(col<cells.size()) for(int j=start;j<Math.min(start+length,cells.get(col).size());j++)
                        fonts.text(canvas,cells.get(col).get(j),x+4,y-15-(j-start)*14,size);
                }
                y-=h;
            }
        }
        y-=12;
    }
}
