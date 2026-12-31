package com.torchv.documentintelligence.tools;

import com.torchv.documentintelligence.domain.model.*;
import com.torchv.documentintelligence.infrastructure.pdf.PdfDocumentLoader;
import com.torchv.documentintelligence.tools.PdfTextEditor.Target;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.poi.wp.usermodel.HeaderFooterType;
import org.apache.poi.xwpf.usermodel.*;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.STTabJc;

/** Build editable Word paragraphs, using PDF baselines instead of parser block boundaries. */
public final class WordExport {
    private WordExport() {}

    private record Line(List<Target> runs) {
        Target first(){return runs.get(0);}
        float x(){return first().area().x();}
        float y(){return first().baseline();}
        float size(){return first().size();}
        float end(){var a=runs.get(runs.size()-1).area();return a.x()+a.w();}
        boolean centered(float width){return end()-x()<width*.8f && Math.abs(x()+end()-width)<9;}
        boolean marker(){
            return runs.size()>1 && runs.get(1).area().x()-x()>size()
                    && first().area().text().matches("[•·▪◦\\uf0b7]|\\(?[a-zA-Z0-9]+(?:\\.\\d+)*[.)]");
        }
        boolean form(){return runs.stream().anyMatch(r->r.raw().contains("___"));}
        boolean heading(){return runs.stream().allMatch(r->face(r).contains("bold"));}
    }

    private static int twips(float points){return Math.round(20*points);}
    private static BigInteger units(float points){return BigInteger.valueOf(twips(points));}

    public static byte[] convert(byte[] bytes,ParsedDocument parsed,String mode,boolean forceOcr) throws IOException {
        PdfPages.check(List.of("layout","flow").contains(mode),"Word 排版模式无效");
        boolean layout=mode.equals("layout");
        var pages=parsed.blocks().stream().collect(Collectors.groupingBy(DocumentBlock::page));
        try(var pdf=PdfDocumentLoader.open(bytes,"");var doc=new XWPFDocument()){
            var box=pdf.getPage(0).getCropBox();
            float width=box.getWidth(), height=box.getHeight();
            float margin=Math.min(24,width*.05f), top=Math.min(72,height*.1f);
            var section=doc.getDocument().getBody().addNewSectPr();
            var size=section.addNewPgSz();
            size.setW(units(width));size.setH(units(height));
            var margins=section.addNewPgMar();
            margins.setTop(units(top));margins.setBottom(units(Math.min(42,height*.06f)));
            margins.setLeft(units(margin));margins.setRight(units(margin));
            margins.setHeader(units(12));margins.setFooter(units(34));
            boolean footer=false;
            Line previous=null;
            for(int n=1;n<=pdf.getNumberOfPages();n++){
                var page=pdf.getPage(n-1);
                var blocks=pages.getOrDefault(n,List.of());
                boolean fallback=forceOcr || page.getRotation()!=0 || page.getCropBox().getWidth()!=width
                        || page.getCropBox().getHeight()!=height || blocks.stream().anyMatch(b->b.type()==BlockType.TABLE);
                var lines=fallback?new ArrayList<Line>():lines(PdfTextEditor.read(pdf,n,false).targets());
                // Form XObjects, scans and unsupported writing directions can leave only a few native glyphs.
                int nativeChars=lines.stream().flatMap(l->l.runs.stream()).mapToInt(t->t.raw().length()).sum();
                int parsedChars=blocks.stream().mapToInt(b->b.text().strip().length()).sum();
                boolean newPage=layout && !doc.getBodyElements().isEmpty();
                if(lines.isEmpty() || nativeChars<parsedChars*.9){
                    DocumentExports.wordBlocks(doc,blocks,newPage);
                    previous=null;
                    continue;
                }
                if(lines.removeIf(l->l.y()>height*.89 && l.centered(width) && l.runs.size()==1
                        && l.first().area().text().matches("\\d{1,5}"))) footer=true;
                if(n==1 && !lines.isEmpty()){
                    top=Math.min(top,Math.max(0,lines.get(0).y()-lines.get(0).size()));
                    margins.setTop(units(top));
                }
                var links=links(page,lines);
                if(!layout && previous!=null && !lines.isEmpty() && continuesAcross(previous,lines.get(0),width)){
                    var p=doc.getParagraphs().get(doc.getParagraphs().size()-1);
                    int count=0;
                    do{
                        join(p,previous);
                        previous=lines.get(count++);
                        append(p,previous,links);
                    }while(count<lines.size() && continues(previous,lines.get(count),width));
                    if(count==lines.size())continue;
                    lines.subList(0,count).clear();
                }
                writePage(doc,lines,width,margin,top,layout,newPage,links);
                previous=lines.isEmpty()?null:lines.get(lines.size()-1);
            }
            if(footer){
                var p=doc.createFooter(HeaderFooterType.DEFAULT).createParagraph();
                p.setAlignment(ParagraphAlignment.CENTER);
                p.setSpacingAfter(0);
                p.getCTP().addNewFldSimple().setInstr("PAGE");
            }
            var out=new ByteArrayOutputStream();
            doc.write(out);
            return out.toByteArray();
        }
    }

    private static ArrayList<Line> lines(List<Target> targets){
        var sorted=targets.stream().sorted(Comparator.comparingDouble(Target::baseline)).toList();
        var result=new ArrayList<Line>();
        for(int i=0;i<sorted.size();){
            int j=i+1;
            while(j<sorted.size() && sorted.get(j).baseline()-sorted.get(i).baseline()<1.8)j++;
            result.add(new Line(sorted.subList(i,j).stream().sorted(Comparator.comparingDouble(t->t.area().x())).toList()));
            i=j;
        }
        return result;
    }

    private static boolean continues(Line prev,Line cur,float width){
        if(cur.y()-prev.y()>prev.size()*1.52 || cur.marker() || cur.form() || prev.form()
                || Math.abs(cur.size()-prev.size())>1)return false;
        // A single shorter line in an indented clause can happen to be symmetric.
        float left=prev.marker()?prev.runs.get(1).area().x():prev.x();
        if(Math.abs(cur.x()-left)<2 && prev.end()>width*.72f)return true;
        return cur.centered(width)==prev.centered(width) && (prev.centered(width) || prev.end()>width*.72f);
    }

    private static boolean continuesAcross(Line last,Line first,float width){
        return !last.heading() && !first.heading() && !first.marker() && !last.form() && !first.form()
                && Math.abs(first.x()-last.x())<2 && last.end()>width*.78 && Math.abs(first.size()-last.size())<1
                && !last.runs.get(last.runs.size()-1).area().text().matches(".*[.!?。！？:：]$");
    }

    private static void join(XWPFParagraph p,Line last){
        String before=last.runs.get(last.runs.size()-1).area().text();
        if(!before.endsWith("-") && !before.matches(".*[\\p{IsHan}，。]$"))p.createRun().setText(" ");
    }

    private static Map<Target,String> links(PDPage page,List<Line> lines) throws IOException {
        var result=new IdentityHashMap<Target,String>();
        var box=page.getCropBox();
        for(var annotation:page.getAnnotations()){
            if(!(annotation instanceof PDAnnotationLink link) || !(link.getAction() instanceof PDActionURI action)
                    || link.getRectangle()==null || action.getURI()==null)continue;
            URI uri;
            try{uri=URI.create(action.getURI());}catch(IllegalArgumentException ignored){continue;}
            if(uri.getHost()==null || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())))continue;
            var rect=link.getRectangle();
            for(var line:lines){
                float y=box.getUpperRightY()-line.y()+line.size()*.35f;
                if(y<rect.getLowerLeftY() || y>rect.getUpperRightY())continue;
                for(var t:line.runs){
                    float x=box.getLowerLeftX()+t.area().x();
                    if(x>=rect.getLowerLeftX()-2 && x+t.area().w()<=rect.getUpperRightX()+2)
                        result.put(t,uri.toASCIIString());
                }
            }
        }
        return result;
    }

    private static void writePage(XWPFDocument doc,List<Line> lines,float width,float margin,float top,
                                  boolean layout,boolean newPage,Map<Target,String> links){
        for(int i=0;i<lines.size();){
            var first=lines.get(i);
            int j=i+1;
            while(j<lines.size() && continues(lines.get(j-1),lines.get(j),width))j++;
            var p=doc.createParagraph();
            if(i==0 && newPage)p.setPageBreak(true);
            boolean centered=first.centered(width) && lines.subList(i,j).stream().allMatch(l->l.centered(width));
            float pitch=j>i+1?(lines.get(j-1).y()-first.y())/(j-i-1):first.size()*1.15f;
            float gap=i>0?first.y()-lines.get(i-1).y()-pitch:first.y()-top-first.size();
            p.setSpacingBefore(twips(Math.max(0,layout?gap:Math.min(gap,12))));
            p.setSpacingAfter(0);
            if(layout)p.setSpacingBetween(pitch,LineSpacingRule.EXACT);
            else {
                p.setSpacingBetween(1.0);
                if(first.heading())p.setKeepNext(true);
            }
            if(centered)p.setAlignment(ParagraphAlignment.CENTER);
            else {
                float body=first.marker()?first.runs.get(1).area().x():j>i+1?lines.get(i+1).x():first.x();
                p.setIndentationLeft(twips(body-margin));
                if(first.x()<body-1)p.setIndentationHanging(twips(body-first.x()));
                if(first.x()>body+1)p.setIndentationFirstLine(twips(first.x()-body));
                if(first.marker()){
                    var tab=p.getCTP().getPPr().addNewTabs().addNewTab();
                    tab.setVal(STTabJc.LEFT);
                    tab.setPos(units(body-margin));
                }
            }
            for(int k=i;k<j;k++){
                var line=lines.get(k);
                if(k>i){
                    if(layout || centered)p.createRun().addBreak();
                    else join(p,lines.get(k-1));
                }
                append(p,line,links);
            }
            i=j;
        }
    }

    private static String face(Target t){return String.valueOf(t.font()).toLowerCase(Locale.ROOT);}

    private static void append(XWPFParagraph p,Line line,Map<Target,String> links){
        Target previous=null;
        for(var t:line.runs){
            var run=links.containsKey(t)?p.createHyperlinkRun(links.get(t)):p.createRun();
            var face=face(t);
            String font=face.contains("times")?"Times New Roman":face.contains("courier")?"Courier New":
                    face.contains("calibri")?"Calibri":"Arial";
            run.setFontFamily(font);
            run.setFontFamily(face.contains("hei")?"Microsoft YaHei":"SimSun",XWPFRun.FontCharRange.eastAsia);
            run.setFontSize((double)Math.round(t.size()*2)/2);
            if(face.contains("bold"))run.setBold(true);
            if(face.contains("italic")||face.contains("oblique"))run.setItalic(true);
            if(t.rgb()!=0)run.setColor("%06X".formatted(t.rgb()&0xffffff));
            String text=t.raw().replaceAll("[\\p{Cc}\\u00a0]+"," ").replace('\uf0b7','•');
            if(previous!=null){
                float gap=t.area().x()-previous.area().x()-previous.area().w();
                if(previous==line.first() && line.marker())run.addTab();
                else if(gap>t.size()*.16f && !previous.raw().endsWith(" ") && !text.startsWith(" "))run.setText(" ");
            } else text=text.stripLeading();
            if(t==line.runs.get(line.runs.size()-1))text=text.stripTrailing();
            run.setText(text);
            previous=t;
        }
    }
}
