package com.torchv.documentintelligence.tools;

import com.torchv.documentintelligence.tools.PdfTextEditor.Target;
import java.awt.Color;
import java.io.IOException;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;

/** Shared paragraph geometry for the live editor and PDF export. All distances are points. */
public final class PdfFlow {
    public record Edit(int id,String text,Float size,Boolean bold,Boolean italic,String color,Float x,Float y) {}
    public record Block(int id,String text,boolean field,float x,float y,float width,float height,
                        float size,float leading,String font,boolean bold,boolean italic,String color,
                        boolean center,int sheet,int lastSheet) {}
    public record Result(List<Block> blocks,List<PDPage> pages) {}
    private record Ink(int sheet,float x,float baseline,String value,String font,float size,int color,boolean center,float width) {}
    private final PDPage page;
    private final PDDocument doc;
    private final PdfTextEditor editor;
    private final PdfFonts fonts;
    private final float width,height;
    private final List<Block> blocks=new ArrayList<>();
    private final List<Ink> ink=new ArrayList<>();
    private final Set<Integer> remove=new HashSet<>();
    private final Map<Integer,Float> move=new HashMap<>();
    private final Map<String,Map<Integer,PDFont>> glyphs=new HashMap<>();
    private int lastSheet;

    private PdfFlow(PDDocument doc,PDPage page,PdfTextEditor editor,PdfFonts fonts) {
        this.doc=doc;this.page=page;this.editor=editor;this.fonts=fonts;
        width=page.getCropBox().getWidth();
        height=page.getCropBox().getHeight();
    }

    static Result layout(PDDocument doc,PDPage page,PdfTextEditor editor,PdfFonts fonts,List<Edit> edits) throws IOException {
        return new PdfFlow(doc,page,editor,fonts).compose(edits,0);
    }

    private static class Row {
        final List<Target> items=new ArrayList<>();
        float x,end,base,size;
        boolean field;
        String text="";
        Row(Target t) {
            x=t.area().x();base=t.baseline();size=t.size();field=t.area().field();add(t);
        }
        void add(Target t) {
            if(!items.isEmpty() && t.area().x()-end>size*.16 && !text.endsWith(" "))text+=" ";
            items.add(t);end=t.area().x()+t.area().w();
            text+=t.raw().replace('\u00a0',' ');
        }
        boolean bullet(){return text.strip().matches("[•◦▪·]|[0-9]+[.)]");}
        int id(){return items.get(0).area().id();}
        String face(){return String.valueOf(items.get(0).font()).toLowerCase(Locale.ROOT);}
        boolean bold(){return face().contains("bold");}
        boolean italic(){return face().contains("italic")||face().contains("oblique");}
    }

    private List<List<Row>> paragraphs(){
        List<Row> rows=new ArrayList<>();
        List<Target> sorted=editor.targets().stream().sorted(Comparator.comparingDouble(Target::baseline)).toList();
        for(int i=0;i<sorted.size();){
            int j=i+1;
            while(j<sorted.size() && sorted.get(j).baseline()-sorted.get(i).baseline()<1.8)j++;
            Row row=null;
            for(var t:sorted.subList(i,j).stream().sorted(Comparator.comparingDouble(a->a.area().x())).toList()){
                if(row==null||row.field||t.area().field()||t.area().x()-row.end>row.size*.75f
                        ||t.area().x()<row.end-2||Math.abs(row.size-t.size())>1.5f){
                    row=new Row(t);rows.add(row);
                }else row.add(t);
            }
            i=j;
        }
        List<List<Row>> groups=new ArrayList<>();
        Row prev=null;
        for(Row row:rows){
            boolean join=prev!=null && !prev.field && !row.field && !row.bullet() && !prev.bullet()
                    && Math.abs(row.size-prev.size)<1 && Math.abs(prev.x-row.x)<row.size*.8f
                    && row.base-prev.base>row.size*.8 && row.base-prev.base<row.size*1.55
                    && (prev.end-prev.x)>(width-prev.x)*.63 && !centered(prev)
                    && !row.text.strip().matches("^([•▪]|\\d+[.)])\\s+.*");
            if(!join)groups.add(new ArrayList<>());
            groups.get(groups.size()-1).add(row);prev=row;
        }
        return groups;
    }

    private boolean centered(Row row) {
        return !row.field && row.end-row.x<width*.75 && Math.abs(row.x+row.end-width)<6;
    }

    private static String content(List<Row> rows){
        StringBuilder text=new StringBuilder();
        for(var row:rows){
            // Control glyphs in a PDF text object do not constitute author-entered line breaks.
            String value=row.text.replaceAll("[\\p{Cc}\\s\\u00a0]+"," ").strip();
            if(value.isEmpty())continue;
            if(!text.isEmpty() && text.charAt(text.length()-1)!='-' &&
                    (text.charAt(text.length()-1)<0x2e80 && value.charAt(0)<0x2e80))text.append(' ');
            text.append(value);
        }
        return text.toString();
    }

    private Result compose(List<Edit> edits,float tighten) throws IOException {
        PdfPages.check(edits!=null && edits.size()<=500,"单页修改过多");
        var byId=new LinkedHashMap<Integer,Edit>();
        int chars=0;
        for(var edit:edits){
            PdfPages.check(edit!=null && edit.text!=null && (chars+=edit.text.length())<=80000
                    && edit.text.chars().noneMatch(c->Character.isISOControl(c)&&c!='\n'&&c!='\t'&&c!='\r')
                    && (edit.size==null||edit.size>=6 && edit.size<=96)
                    && (edit.color==null||edit.color.matches("#[a-fA-F0-9]{6}"))
                    && byId.put(edit.id,edit)==null,"段落修改参数无效或文字过多");
        }
        var groups=paragraphs();
        float bottom=height-18, top=Math.min(52,height*.07f);
        float right=width*.92f;
        for(var group:groups)for(var r:group){
            if(pinned(r))bottom=Math.min(bottom,r.base-r.size*1.35f);
            if(!r.field && r.end<=width)right=Math.max(right,r.end);
        }
        // An edit can push a final heading just past the footer. Distribute that
        // excess over paragraph whitespace before allocating a continuation.
        float[] gaps=new float[groups.size()];
        float room=0, bodyEnd=0;
        for(int i=0;i<groups.size();i++){
            var group=groups.get(i);
            var row=group.get(0);
            if(pinned(row)||row.field)continue;
            if(i>0){
                var before=groups.get(i-1);
                var prev=before.get(before.size()-1);
                if(!prev.field && !pinned(prev)){
                    float gap=row.base-prev.base;
                    gaps[i]=Math.max(0,Math.min(row.size*.7f,gap-Math.max(row.size,prev.size)*1.45f));
                    room+=gaps[i];
                }
            }
            bodyEnd=Math.max(bodyEnd,group.get(group.size()-1).base+row.size*.2f);
        }
        float offset=0;
        int sheet=0;
        for(int i=0;i<groups.size();i++){
            var group=groups.get(i);
            var row=group.get(0);
            var last=group.get(group.size()-1);
            Edit edit=byId.remove(row.id());
            boolean fixed=pinned(row);
            offset-=tighten*gaps[i];
            boolean center=centered(row);
            float x=row.x;
            float available=Math.max(right,row.end)-x;
            if(center){x=Math.min(row.x,width*.07f);available=width-2*x;}
            if(row.field||row.bullet())available=row.end-row.x;
            if(i+1<groups.size()){
                var next=groups.get(i+1).get(0);
                if(Math.abs(row.base-next.base)<2 && next.x>row.x)
                    available=Math.min(available,next.x-x-1);
            }
            available=Math.max(1,available);
            String original=content(group);
            float leading=group.size()>1?(last.base-row.base)/(group.size()-1):row.size*1.2f;
            float size=edit!=null && edit.size!=null?edit.size:row.size;
            leading=Math.max(leading,size*1.13f);
            float base=row.base+(fixed?0:offset);
            int part=fixed?0:sheet;
            boolean changed=edit!=null && (!edit.text.equals(original)||edit.size!=null||edit.bold!=null||edit.italic!=null||edit.color!=null);
            boolean bold=edit!=null&&edit.bold!=null?edit.bold:row.bold();
            boolean italic=edit!=null&&edit.italic!=null?edit.italic:row.italic();
            String font=row.face().contains("times")?"Times":row.face().contains("courier")?"Courier":"Arial";
            String face=font+(bold?" Bold":"")+(italic?" Italic":"");
            int color=edit!=null&&edit.color!=null?Color.decode(edit.color).getRGB():row.items.get(0).rgb();
            String value=changed?edit.text:original;
            boolean spill=!fixed && (part>0||offset>0 && last.base+offset>bottom);
            if(spill && !changed && part==0 && tighten==0 && room>0){
                float needed=bodyEnd+offset-bottom+1;
                if(needed>0 && needed<=room)
                    return new PdfFlow(doc,page,editor,fonts).compose(edits,needed/room);
            }
            if(row.field && !fixed && !spill && Math.abs(offset)>.01f){
                for(Target t:row.items)for(int k=t.first();k<=t.last();k++)move.put(k,offset);
            }
            int firstPart=part;
            float start=base;
            float blockHeight=last.base-row.base+row.size*1.06f;
            if(changed||spill){
                if(!row.field)for(Row r:group)for(Target t:r.items)for(int k=t.first();k<=t.last();k++)remove.add(k);
                var lines=wrap(value,face,size,available-(row.field?6:0));
                if(fixed||row.field)PdfPages.check(lines.size()==1,"页码或表单栏仅支持单行，长内容请插入正文段落");
                PdfPages.check(!row.field||!spill,"表单栏空间不足，请在表单前插入空白页");
                if(!fixed && size>row.size)base+=size-row.size;
                for(int n=0;n<lines.size();n++){
                    if(n>0)base+=leading;
                    if(!fixed && base+size*.18f>(part==0?bottom:height-30)){
                        part++;base=top+size;
                    }
                    if(n==0){start=base;firstPart=part;}
                    PdfPages.check(part<=8,"新增内容过多，请分批插入");
                    ink.add(new Ink(part,x+(row.field?3:0),base-(row.field?1:0),lines.get(n),face,size,color,center,available));
                }
                if(!fixed){
                    offset=base-last.base;
                    sheet=part;lastSheet=Math.max(lastSheet,sheet);
                }
                blockHeight=lines.size()*leading;
            }else if(!fixed && Math.abs(offset)>.01){
                for(Row r:group)for(Target t:r.items)for(int k=t.first();k<=t.last();k++)move.put(k,offset);
            }
            blocks.add(new Block(row.id(),value,row.field,x,start-size*.86f,available,blockHeight,size,leading,font,
                    bold,italic,hex(color),center,firstPart,part));
        }
        for(Edit edit:byId.values()){
            PdfPages.check(edit.id<0 && edit.x!=null && edit.y!=null && edit.x>=0 && edit.y>=0
                    && edit.x<width-12 && edit.y<height-6,"无法定位插入位置，请重新选择");
            float size=edit.size==null?12:edit.size;
            float leading=size*1.3f;
            float available=width-edit.x-Math.min(width*.06f,(width-edit.x)/4);
            String face="Arial"+(Boolean.TRUE.equals(edit.bold)?" Bold":"")+(Boolean.TRUE.equals(edit.italic)?" Italic":"");
            int color=edit.color==null?0:Color.decode(edit.color).getRGB();
            var lines=wrap(edit.text,face,size,available);
            float base=edit.y+size*.86f;
            int part=0;
            for(var line:lines){
                if(base>height-3){part++;base=top+size;}
                PdfPages.check(part<=8,"插入内容过多");
                ink.add(new Ink(part,edit.x,base,line,face,size,color,false,available));base+=leading;
            }
            lastSheet=Math.max(lastSheet,part);
            blocks.add(new Block(edit.id,edit.text,false,edit.x,edit.y,available,lines.size()*leading,size,leading,
                    "Arial",Boolean.TRUE.equals(edit.bold),Boolean.TRUE.equals(edit.italic),hex(color),false,0,part));
        }
        editor.rewrite(doc,page,remove,move);
        var sheets=new ArrayList<PDPage>();sheets.add(page);
        for(int i=1;i<=lastSheet;i++){
            var extra=new PDPage(new PDRectangle(width,height));
            extra.setRotation(page.getRotation());
            doc.getPages().insertAfter(extra,sheets.get(i-1));sheets.add(extra);
        }
        for(int i=0;i<sheets.size();i++)paint(sheets.get(i),i);
        return new Result(blocks,sheets);
    }

    private boolean footer(Row r){return r.base>height*.88f && r.text.strip().matches("[-– ]*\\d{1,5}[-– ]*");}
    private boolean pinned(Row r){return footer(r)||r.field && r.base>height*.6f;}
    private static String hex(int c){return "#%06x".formatted(c&0xffffff);}

    private PDFont glyph(String face,int cp)throws IOException{
        var cache=glyphs.computeIfAbsent(face,k->new HashMap<>());
        if(!cache.containsKey(cp))cache.put(cp,fonts.glyph(face,cp));
        return cache.get(cp);
    }

    private List<String> wrap(String text,String face,float size,float width) throws IOException {
        var lines=new ArrayList<String>();
        for(String line:text.replace("\r\n","\n").replace('\r','\n').replace("\t","    ").split("\n",-1)){
            if(line.isEmpty()){lines.add("");continue;}
            int start=0;
            while(start<line.length()){
                int end=start,boundary=start;
                float length=0;
                while(end<line.length()){
                    int cp=line.codePointAt(end);
                    float advance=glyph(face,cp).getStringWidth(Character.toString(cp))*size/1000;
                    if(end!=start && length+advance>width+.15f)break;
                    end+=Character.charCount(cp);length+=advance;
                    if(Character.isWhitespace(cp)||cp>=0x2e80||cp=='-')boundary=end;
                }
                if(end<line.length() && boundary>start && !Character.isWhitespace(line.codePointAt(end)))end=boundary;
                lines.add(line.substring(start,end).stripTrailing());
                start=end;
                while(start<line.length() && line.charAt(start)==' ')start++;
                PdfPages.check(lines.size()<=1500,"单段行数过多");
            }
        }
        return lines;
    }

    private void paint(PDPage target,int part)throws IOException {
        if(ink.stream().noneMatch(r->r.sheet==part))return;
        var box=target.getCropBox();
        try(var c=new PDPageContentStream(doc,target,PDPageContentStream.AppendMode.APPEND,true,true)){
            for(var r:ink){
                if(r.sheet!=part||r.value.isBlank())continue;
                float x=r.x;
                if(r.center){
                    float length=0;
                    for(int cp:r.value.codePoints().toArray())length+=glyph(r.font,cp).getStringWidth(Character.toString(cp))*r.size/1000;
                    x+=(r.width-length)/2;
                }
                c.setNonStrokingColor(new Color(r.color));
                c.beginText();
                c.newLineAtOffset(box.getLowerLeftX()+x,box.getUpperRightY()-r.baseline);
                PDFont current=null;
                var run=new StringBuilder();
                for(int cp:r.value.codePoints().toArray()){
                    PDFont next=glyph(r.font,cp);
                    if(next!=current){
                        if(!run.isEmpty())c.showText(run.toString());
                        run.setLength(0);
                        c.setFont(next,r.size);
                        current=next;
                    }
                    run.appendCodePoint(cp);
                }
                if(!run.isEmpty())c.showText(run.toString());
                c.endText();
            }
        }
    }
}
