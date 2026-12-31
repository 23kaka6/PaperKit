package com.torchv.documentintelligence.tools;

import java.awt.Color;
import java.io.IOException;
import java.io.Writer;
import java.util.*;
import java.util.regex.Pattern;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.contentstream.operator.color.*;
import org.apache.pdfbox.cos.*;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdfwriter.ContentStreamWriter;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

/** Edit only horizontal, visible text in the page stream. XObjects stay untouched. */
public final class PdfTextEditor extends PDFTextStripper {
    public record Change(int id, String text) {}
    public record Area(int id, String text, boolean field, float x, float y, float w, float h) {}
    private record Glyph(String text, float x, float end) {}
    record Target(Area area, int first, int last, float size, float baseline, String font, int rgb, String raw) {}
    private record Rise(float original,float factor) {}
    private final Map<Integer,Rise> rises=new HashMap<>();
    List<Target> targets(){return targets;}
    private static final Pattern RULE = Pattern.compile("_{3,}");
    private static final class Run {
        int first, last, color;
        String font;
        float x,y,end,size;
        boolean valid = true;
        final List<Glyph> glyphs = new ArrayList<>();
    }
    private final List<Run> runs = new ArrayList<>();
    private final Map<Integer,Float> shifts = new HashMap<>();
    private final List<Target> targets = new ArrayList<>();
    private int index, depth;
    private Run current;

    private PdfTextEditor() throws IOException {
        addOperator(new SetNonStrokingDeviceRGBColor(this));
        addOperator(new SetNonStrokingDeviceGrayColor(this));
        addOperator(new SetNonStrokingDeviceCMYKColor(this));
        addOperator(new SetNonStrokingColorSpace(this));
        addOperator(new SetNonStrokingColor(this));
        addOperator(new SetNonStrokingColorN(this));
    }

    public static PdfTextEditor read(PDDocument pdf, int page) throws IOException {
        return read(pdf,page,true);
    }

    static PdfTextEditor read(PDDocument pdf, int page, boolean detectFields) throws IOException {
        PdfPages.check(page>=1 && page<=pdf.getNumberOfPages(),"页码超出范围");
        var editor=new PdfTextEditor();
        editor.setStartPage(page);
        editor.setEndPage(page);
        editor.writeText(pdf,Writer.nullWriter());
        editor.group(detectFields);
        return editor;
    }

    public List<Area> areas() { return targets.stream().map(Target::area).toList(); }

    private static boolean show(String name) { return name.equals("Tj") || name.equals("TJ"); }

    @Override protected void processOperator(Operator op,List<COSBase> args) throws IOException {
        if ("Do".equals(op.getName())) return;
        boolean text=depth==0 && show(op.getName());
        if (text) index++;
        var matrix=getTextMatrix();
        var state=getGraphicsState().getTextState();
        boolean capture=text && matrix!=null && state.getFont()!=null && !state.getFont().isVertical()
                && state.getRenderingMode().isFill() && !state.getRenderingMode().isClip();
        float start=0, unit=0;
        if (capture) {
            start=matrix.getTranslateX();
            unit=matrix.getScaleX()*state.getFontSize()*state.getHorizontalScaling()/100;
            current=new Run();
            current.first=current.last=index;
            try {current.color=getGraphicsState().getNonStrokingColor().toRGB();}
            catch (IOException | UnsupportedOperationException ignored) {current.color=0;}
        }
        depth++;
        try {super.processOperator(op,args);}
        finally {depth--;}
        if(capture) {
            if (current.valid && !current.glyphs.isEmpty() && unit>0 && getTextMatrix()!=null) {
                // An empty TJ with an equivalent advance leaves subsequent relative text in place.
                shifts.put(index,-1000*(getTextMatrix().getTranslateX()-start)/unit);
                rises.put(index,new Rise(state.getRise(),state.getFontSize()/current.size));
                runs.add(current);
            }
            current=null;
        }
    }

    @Override protected void processTextPosition(TextPosition pos) {
        if(current==null)return;
        var m=pos.getTextMatrix();
        var text=pos.getUnicode();
        float x=m.getTranslateX(), y=pos.getPageHeight()-m.getTranslateY(), size=m.getScalingFactorY();
        if(text==null || text.isEmpty() || text.contains("\uFFFD") || text.indexOf(0)>=0
                || Math.abs(m.getShearX())>.01f || Math.abs(m.getShearY())>.01f || m.getScaleX()<=0
                || m.getScaleY()<=0 || size<2 || size>300) {
            current.valid=false;return;
        }
        if(current.glyphs.isEmpty()) {
            current.x=x; current.y=y; current.size=size; current.font=pos.getFont().getName();
        } else if(Math.abs(y-current.y)>.8 || x<current.end-1.5*size)current.valid=false;
        current.end=x+pos.getWidthDirAdj();
        current.glyphs.add(new Glyph(text,x,current.end));
    }

    private void group(boolean detectFields) {
        Run last=null;
        for(var run:runs) {
            if(last!=null && run.first==last.last+1 && Math.abs(run.y-last.y)<.8
                    && run.x>=last.end-1 && run.x-last.end<last.size*.48
                    && Math.abs(run.size-last.size)<.5 && Objects.equals(run.font,last.font) && run.color==last.color) {
                if(run.x-last.end>last.size*.18)last.glyphs.add(new Glyph(" ",last.end,run.x));
                last.last=run.last;
                last.end=run.end;
                last.glyphs.addAll(run.glyphs);
            } else {
                if(last!=null) finish(last,detectFields);
                last=run;
            }
        }
        if(last!=null)finish(last,detectFields);
    }

    private void finish(Run run,boolean detectFields) {
        StringBuilder text=new StringBuilder();
        float start=run.x, end=start;
        for(var glyph:run.glyphs){
            // A single TJ can contain both a paragraph number and its indented text.
            if(!detectFields && glyph.x-end>run.size*.75f && !text.isEmpty()){
                if(!text.toString().isBlank())add(run,start,end,text.toString(),false);
                text.setLength(0);
                start=glyph.x;
            }
            text.append(glyph.text);
            end=glyph.end;
        }
        if(text.toString().isBlank() || run.end-run.x<1)return;
        var match=RULE.matcher(text);
        if(!detectFields || !match.find()){
            add(run,start,run.end,text.toString(),false);
            return;
        }
        // Underlines are form blanks. Retain the full original text, including the prompt.
        do {
            int pos=0;
            float left=run.x,right=run.end;
            for(var g:run.glyphs) {
                if(pos==match.start())left=g.x;
                pos+=g.text.length();
                if(pos>=match.end()){right=g.end;break;}
            }
            add(run,left,right,"",true);
        }while(match.find());
    }

    private void add(Run r,float x,float end,String text,boolean field) {
        if(end<=x)return;
        Area area=new Area(targets.size(),text.strip(),field,x,r.y-r.size*.86f,end-x,r.size*1.05f);
        targets.add(new Target(area,r.first,r.last,r.size,r.y,r.font,r.color,text));
    }

    public void apply(PDDocument document, PDPage page, List<Change> changes, PdfFonts fonts) throws IOException {
        PdfPages.check(changes.size()<=1000,"单页修改过多");
        var painted=new LinkedHashMap<Target,String>();
        var removed=new HashSet<Integer>();
        for(Change change:changes){
            PdfPages.check(change!=null && change.id>=0 && change.id<targets.size() && change.text!=null
                    && change.text.length()<=2000 && change.text.chars().noneMatch(Character::isISOControl),"原文修改参数无效");
            var target=targets.get(change.id);
            if(target.area.text.equals(change.text))continue;
            if(!target.area.field)for(int i=target.first;i<=target.last;i++)removed.add(i);
            painted.put(target,change.text);
        }
        if(!removed.isEmpty())rewrite(document,page,removed,Map.of());
        if(painted.isEmpty())return;
        var box=page.getCropBox();
        try(var stream=new PDPageContentStream(document,page,PDPageContentStream.AppendMode.APPEND,true,true)){
            for(var entry:painted.entrySet()) {
                var target=entry.getKey();
                String value=entry.getValue();
                if(value.isBlank())continue;
                var a=target.area;
                float pad=a.field?Math.min(4,a.w*.05f):0;
                stream.setNonStrokingColor(new Color(target.rgb));
                fonts.fit(stream,value,target.font,box.getLowerLeftX()+a.x+pad,
                        box.getUpperRightY()-target.baseline+(a.field?1:0),target.size,a.w-2*pad,
                        !a.field && a.w<box.getWidth()*.75f && Math.abs(2*a.x+a.w-box.getWidth())<6);
            }
        }
    }

    void rewrite(PDDocument pdf, PDPage page, Set<Integer> removed, Map<Integer,Float> moves) throws IOException {
        if(removed.isEmpty() && moves.isEmpty())return;
        var tokens=new PDFStreamParser(page).parse();
        var result=new ArrayList<Object>(tokens.size());
        int count=0;
        for(var token:tokens) {
            if(!(token instanceof Operator op) || !show(op.getName())){result.add(token);continue;}
            count++;
            if(removed.contains(count)){
                var blank=new COSArray();
                blank.add(new COSFloat(shifts.get(count)));
                result.set(result.size()-1,blank);
                result.add(Operator.getOperator("TJ"));
            }else if(moves.containsKey(count)){
                // Ts moves glyphs without disturbing the line matrix or the original advance.
                var rise=rises.get(count);
                var operand=result.remove(result.size()-1);
                result.add(new COSFloat(rise.original-moves.get(count)*rise.factor));
                result.add(Operator.getOperator("Ts"));
                result.add(operand);
                result.add(token);
                result.add(new COSFloat(rise.original));
                result.add(Operator.getOperator("Ts"));
            }else result.add(token);
        }
        PdfPages.check(count==index,"页面包含特殊文本指令，请改用添加文字");
        var stream=new PDStream(pdf);
        try(var out=stream.createOutputStream(COSName.FLATE_DECODE)){
            new ContentStreamWriter(out).writeTokens(result);
        }
        page.setContents(stream);
    }
}
