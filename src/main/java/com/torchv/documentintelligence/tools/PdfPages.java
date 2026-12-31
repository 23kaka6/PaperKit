package com.torchv.documentintelligence.tools;

import java.awt.Color;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Base64;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.PDFMergerUtility;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.springframework.web.multipart.MultipartFile;

public final class PdfPages {
    private PdfPages() {}

    public record Mark(String type, float x, float y, float w, float h, String text, String color, float size,
                       String png, int sheet) {}
    public record Page(int page, int rotation, List<Mark> marks, List<PdfTextEditor.Change> changes, List<PdfFlow.Edit> flow) {}
    public record Range(int start, int end) {}

    public static void check(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    public static byte[] save(PDDocument pdf) throws IOException {
        var bytes = new ByteArrayOutputStream();
        pdf.save(bytes);
        return bytes.toByteArray();
    }

    public static byte[] preview(PDDocument pdf, int page) throws IOException {
        return render(pdf,renderer(pdf),page,1500);
    }

    public static List<String> thumbnails(PDDocument pdf,int start,int count) throws IOException {
        check(start>0 && start<=pdf.getNumberOfPages() && count>0 && count<=15,"预览范围超出限制");
        var images=new java.util.ArrayList<String>();
        var renderer=renderer(pdf);
        for(int i=start;i<start+count && i<=pdf.getNumberOfPages();i++)
            images.add(Base64.getEncoder().encodeToString(render(pdf,renderer,i,340)));
        return images;
    }

    private static PDFRenderer renderer(PDDocument pdf) {
        var renderer = new PDFRenderer(pdf);
        renderer.setSubsamplingAllowed(true);
        return renderer;
    }

    private static byte[] render(PDDocument pdf,PDFRenderer renderer,int page,int edge) throws IOException {
        check(page >= 1 && page <= pdf.getNumberOfPages(), "页码超出范围");
        var box = pdf.getPage(page-1).getCropBox();
        var image = renderer.renderImage(page-1, edge / Math.max(box.getWidth(), box.getHeight()));
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }

    public static byte[] merge(List<MultipartFile> files) throws IOException {
        check(files.size() >= 2 && files.size() <= 10, "请选择 2 至 10 个 PDF");
        var merger = new PDFMergerUtility();
        try (var dest = new PDDocument()) {
            for (var file : files) {
                try (var source = Loader.loadPDF(file.getBytes())) {
                    merger.appendDocument(dest, source);
                }
            }
            return save(dest);
        }
    }

    private static PDPage copy(PDDocument target, PDPage original) throws IOException {
        var imported = target.importPage(original);
        imported.setResources(original.getResources());
        return imported;
    }

    public static byte[] extract(PDDocument pdf, List<Range> ranges) throws IOException {
        check(!ranges.isEmpty() && ranges.size()<=1000,"请指定 1 至 1000 个范围");
        try(var dest=new PDDocument()) {
            for(var r:ranges) {
                check(r!=null && r.start>=1 && r.end>=r.start && r.end<=pdf.getNumberOfPages(),"拆分页码超出范围");
                check(dest.getNumberOfPages()+r.end-r.start+1<=pdf.getNumberOfPages(),"提取页数超出原文档");
                for(int i=r.start;i<=r.end;i++)copy(dest,pdf.getPage(i-1));
            }
            return save(dest);
        }
    }

    public static byte[] split(PDDocument pdf, List<Range> ranges) throws IOException {
        check(!ranges.isEmpty() && ranges.size() <= 1000, "请指定 1 至 1000 个拆分范围");
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            int part = 0, count = 0;
            for (Range r : ranges) {
                check(r != null && r.start >= 1 && r.start <= r.end && r.end <= pdf.getNumberOfPages(), "拆分页码超出范围");
                count += r.end - r.start + 1;
                check(count <= Math.max(1000, pdf.getNumberOfPages()), "重复拆分页数过多");
                try (var dest = new PDDocument()) {
                    for (int i=r.start; i<=r.end; i++) copy(dest, pdf.getPage(i-1));
                    byte[] data = save(dest);
                    if (ranges.size() == 1) return data;
                    zip.putNextEntry(new ZipEntry("part-%03d-p%d-%d.pdf".formatted(++part,r.start,r.end)));
                    zip.write(data);
                    zip.closeEntry();
                    check(bytes.size() <= 150_000_000, "输出超过 150 MB，请分批拆分");
                }
            }
        }
        return bytes.toByteArray();
    }

    public static byte[] edit(PDDocument pdf, List<Page> plan) throws IOException {
        check(!plan.isEmpty() && plan.size() <= pdf.getNumberOfPages()+100, "请至少保留一页，新增页不能超过 100 页");
        int signatures=0;
        for(var spec:plan)if(spec!=null && spec.marks!=null){
            check(spec.marks.size()<=500,"单页标注过多");
            for(var mark:spec.marks){
                check(mark!=null,"缺少标注");
                if("signature".equals(mark.type))check(++signatures<=50,"每份文件最多添加 50 个签名");
            }
        }
        boolean samePages=plan.size()==pdf.getNumberOfPages();
        for(int i=0;i<plan.size();i++)samePages &= plan.get(i)!=null && plan.get(i).page==i+1;
        if(samePages){
            var fonts=new PdfFonts(pdf);
            // Insert continuation sheets from back to front so original indices stay stable.
            for(int i=plan.size()-1;i>=0;i--){
                var spec=plan.get(i);
                check(spec.rotation%90==0,"旋转角度无效");
                modify(pdf,pdf,pdf.getPage(spec.page-1),spec,fonts);
            }
            return save(pdf);
        }
        try (var dest = new PDDocument()) {
            var fonts = new PdfFonts(dest);
            for (Page spec : plan) {
                check(spec != null && spec.page >= 0 && spec.page <= pdf.getNumberOfPages()
                        && spec.rotation % 90 == 0, "页面参数无效");
                PDPage page;
                if (spec.page == 0) {
                    page = new PDPage(PDRectangle.A4);
                    dest.addPage(page);
                } else {
                    page = copy(dest, pdf.getPage(spec.page-1));
                }
                modify(pdf,dest,page,spec,fonts);
            }
            return save(dest);
        }
    }

    private static void modify(PDDocument source, PDDocument dest, PDPage page, Page spec, PdfFonts fonts) throws IOException {
        var affected=List.of(page);
        if(spec.flow!=null && !spec.flow.isEmpty()){
            check(spec.changes==null||spec.changes.isEmpty(),"请勿同时提交两种正文修改");
            var editor=spec.page==0?PdfTextEditor.read(dest,dest.getNumberOfPages()):PdfTextEditor.read(source,spec.page);
            affected=PdfFlow.layout(dest,page,editor,fonts,spec.flow).pages();
        }
        if(spec.changes!=null && !spec.changes.isEmpty())
            PdfTextEditor.read(source,spec.page).apply(dest,page,spec.changes,fonts);
        for(var sheet:affected)sheet.setRotation(Math.floorMod(sheet.getRotation()+spec.rotation,360));
        if(spec.marks!=null && !spec.marks.isEmpty()){
            var bySheet=new java.util.LinkedHashMap<Integer,List<Mark>>();
            for(var mark:spec.marks){
                check(mark.sheet>=0 && mark.sheet<affected.size(),"标注所在的续页已变化，请重新定位");
                bySheet.computeIfAbsent(mark.sheet,key->new java.util.ArrayList<>()).add(mark);
            }
            for(var entry:bySheet.entrySet())
                draw(dest,affected.get(entry.getKey()),entry.getValue(),fonts);
        }
    }

    public static PdfFlow.Result compose(PDDocument pdf,int number,List<PdfFlow.Edit> edits) throws IOException {
        if(number==0){
            pdf.addPage(new PDPage(PDRectangle.A4));
            number=pdf.getNumberOfPages();
        }
        var editor=PdfTextEditor.read(pdf,number);
        return PdfFlow.layout(pdf,pdf.getPage(number-1),editor,new PdfFonts(pdf),edits);
    }

    public static void previewChanges(PDDocument pdf, int page, List<PdfTextEditor.Change> changes) throws IOException {
        if(!changes.isEmpty())PdfTextEditor.read(pdf,page).apply(pdf,pdf.getPage(page-1),changes,new PdfFonts(pdf));
    }

    private static PDImageXObject signature(PDDocument doc,String png) throws IOException {
        check(png!=null && !png.isEmpty() && png.length()<=500000,"签名为空或过大");
        byte[] data;
        try{data=Base64.getDecoder().decode(png);}
        catch(IllegalArgumentException e){throw new IllegalArgumentException("无效的签名数据");}
        var reader=ImageIO.getImageReadersByFormatName("PNG").next();
        try(var input=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))){
            reader.setInput(input,true,true);
            int width=reader.getWidth(0),height=reader.getHeight(0);
            check(width>0 && width<=1600 && height>0 && height<=600,"签名图像尺寸无效");
            var image=reader.read(0);
            check(image.getColorModel().hasAlpha(),"签名需要透明背景");
            return LosslessFactory.createFromImage(doc,image);
        }catch(IOException e){
            throw new IllegalArgumentException("无法读取签名图像",e);
        }finally{reader.dispose();}
    }

    private static void draw(PDDocument dest, PDPage page, List<Mark> marks, PdfFonts fonts) throws IOException {
        var box = page.getCropBox();
        float w = box.getWidth(), h = box.getHeight();
        try (var c = new PDPageContentStream(dest,page,PDPageContentStream.AppendMode.APPEND,true,true)) {
            c.transform(Matrix.getTranslateInstance(box.getLowerLeftX(),box.getLowerLeftY()));
            // Map upright display coordinates back into the unrotated crop box.
            switch (page.getRotation()) {
                case 90 -> c.transform(new Matrix(0,1,-1,0,w,0));
                case 180 -> c.transform(new Matrix(-1,0,0,-1,w,h));
                case 270 -> c.transform(new Matrix(0,-1,1,0,0,h));
            }
            if (page.getRotation()%180 != 0) { float t=w; w=h; h=t; }
            for (Mark mark : marks) {
                check(mark.x >= 0 && mark.x <= 1 && mark.y >= 0 && mark.y <= 1,"标注位置无效");
                float x = mark.x*w, y = (1-mark.y)*h;
                if("signature".equals(mark.type)){
                    check(mark.w>0 && mark.h>0 && mark.x+mark.w<=1.000001f && mark.y+mark.h<=1.000001f,"签名超出页面范围");
                    c.drawImage(signature(dest,mark.png),x,y-mark.h*h,mark.w*w,mark.h*h);
                    continue;
                }
                check(mark.color != null && mark.color.matches("#[a-fA-F0-9]{6}"), "标注颜色无效");
                c.saveGraphicsState();
                c.setNonStrokingColor(Color.decode(mark.color));
                if ("text".equals(mark.type)) {
                    check(mark.text != null && mark.text.length() <= 1000 && mark.size >= 4 && mark.size <= 144, "文字标注参数无效");
                    fonts.text(c, mark.text, x, y-mark.size*.88f, mark.size);
                } else {
                    check("highlight".equals(mark.type) && mark.w > 0 && mark.w <= 1 && mark.h > 0 && mark.h <= 1, "高亮范围无效");
                    var alpha = new PDExtendedGraphicsState();
                    alpha.setNonStrokingAlphaConstant(.36f);
                    c.setGraphicsStateParameters(alpha);
                    c.addRect(x,y-mark.h*h,mark.w*w,mark.h*h);
                    c.fill();
                }
                c.restoreGraphicsState();
            }
        }
    }
}
