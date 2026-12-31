package com.torchv.documentintelligence.tools;

import com.torchv.documentintelligence.domain.model.*;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.poi.sl.usermodel.PictureData;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.*;

public final class DocumentExports {
    private DocumentExports() {}

    static List<String[]> rows(String text) {
        return text.lines().map(String::strip).filter(s -> !s.matches("[|: \\-]+"))
                .map(s -> s.replaceFirst("^\\|","").replaceFirst("\\|$","").split("(?<!\\\\)\\|",-1))
                .map(a -> Arrays.stream(a).map(s -> s.strip().replace("\\|","|").replace("<br>","\n"))
                        .toArray(String[]::new)).toList();
    }

    static void wordBlocks(XWPFDocument doc, List<DocumentBlock> blocks, boolean newPage) {
        for (var b : blocks) {
            if (b.type() == BlockType.TABLE) {
                List<String[]> data = rows(b.text());
                if (data.isEmpty()) continue;
                int columns = data.stream().mapToInt(a -> a.length).max().orElse(1);
                PdfPages.check((long)columns * data.size() <= 100000, "表格太大，请分批转换");
                var table = doc.createTable(data.size(),columns);
                if(newPage) table.getRow(0).getCell(0).getParagraphs().get(0).setPageBreak(true);
                table.setWidth("100%");
                for (int r=0;r<data.size();r++) {
                    for (int col=0;col<data.get(r).length;col++) {
                        var cell = table.getRow(r).getCell(col);
                        if (r==0) cell.setColor("E6EEFF");
                        cell.setText(data.get(r)[col]);
                    }
                }
            } else {
                var p = doc.createParagraph();
                if(newPage) p.setPageBreak(true);
                boolean heading = b.type()==BlockType.HEADING;
                if (heading) p.setStyle("Heading1");
                var run = p.createRun();
                run.setFontFamily("Microsoft YaHei", XWPFRun.FontCharRange.eastAsia);
                run.setFontSize(heading ? 16 : 11);
                run.setBold(heading);
                String[] lines = b.text().split("\n");
                for (int i=0;i<lines.length;i++) {
                    if (i>0) run.addBreak();
                    run.setText(lines[i]);
                }
            }
            newPage=false;
        }
    }

    public static byte[] excel(ParsedDocument source) throws IOException {
        try (var book = new XSSFWorkbook()) {
            var style = book.createCellStyle();
            style.setWrapText(true);
            var header = book.createCellStyle();
            header.cloneStyleFrom(style);
            var bold = book.createFont();
            bold.setBold(true);
            header.setFont(bold);
            PdfPages.check(source.pageCount()<=500,"页数超过 500，请先拆分");
            for(int page=1;page<=source.pageCount();page++) book.createSheet("第"+page+"页");
            int count=0;
            for (var b : source.blocks()) {
                var sheet = book.getSheetAt(b.page()-1);
                boolean table = b.type()==BlockType.TABLE;
                var data = table ? rows(b.text()) : b.text().lines().map(s -> s.split("\\t| {2,}")).toList();
                int index=0;
                for (var values : data) {
                    PdfPages.check(values.length<=16384 && (count+=values.length)<=300000,"内容过多，请先拆分");
                    var row = sheet.createRow(sheet.getPhysicalNumberOfRows());
                    int height=1;
                    for(int j=0;j<values.length;j++) {
                        String value = values[j];
                        PdfPages.check(value.length()<=32767,"单元格文字过长，请改用 Word 或 Markdown");
                        var cell = row.createCell(j);
                        cell.setCellStyle((table && index==0)||b.type()==BlockType.HEADING ? header : style);
                        if (table && value.matches("-?(0|[1-9]\\d{0,12})(\\.\\d{1,6})?")) cell.setCellValue(Double.parseDouble(value));
                        else cell.setCellValue(value);
                        int width = Math.min(values.length==1 ? 72 : 52, Math.max(16,value.length()*2+3));
                        sheet.setColumnWidth(j,Math.max(sheet.getColumnWidth(j),width*256));
                        height = Math.max(height,1+value.length()*2/width);
                    }
                    row.setHeightInPoints(Math.min(400,20*height));
                    index++;
                }
            }
            var bytes = new ByteArrayOutputStream();
            book.write(bytes);
            return bytes.toByteArray();
        }
    }

    public static byte[] slides(byte[] pdfBytes, ParsedDocument text) throws IOException {
        try (var show = new XMLSlideShow(); var source = Loader.loadPDF(pdfBytes)) {
            PdfPages.check(source.getNumberOfPages()<=300,"演示文稿最多转换 300 页，请先拆分");
            if (text == null) {
                var renderer = new PDFRenderer(source);
                renderer.setSubsamplingAllowed(true);
                long total = 0;
                for (int i=0; i<source.getNumberOfPages(); i++) {
                    var box=source.getPage(i).getCropBox();
                    var image=renderer.renderImage(i,1600f/Math.max(box.getWidth(),box.getHeight()));
                    double w=image.getWidth(), h=image.getHeight();
                    if(i==0) show.setPageSize(new Dimension((int)Math.max(1,w*.6),(int)Math.max(1,h*.6)));
                    var size=show.getPageSize();
                    var data=new ByteArrayOutputStream();
                    ImageIO.write(image,"png",data);
                    total+=data.size();
                    PdfPages.check(total < 120_000_000L,"幻灯片图像过大，请先拆分");
                    var pic=show.createSlide().createPicture(show.addPicture(data.toByteArray(),PictureData.PictureType.PNG));
                    double zoom=Math.min(size.width/w,size.height/h);
                    pic.setAnchor(new Rectangle2D.Double((size.width-w*zoom)/2,(size.height-h*zoom)/2,w*zoom,h*zoom));
                }
            } else {
                show.setPageSize(new Dimension(960,540));
                var pages=new ArrayList<List<String>>();
                for (int i=0;i<text.pageCount();i++) pages.add(new ArrayList<>());
                for (var b : text.blocks()) {
                    for (var line : b.text().split("\n")) {
                        int[] chars=line.codePoints().toArray();
                        for (int pos=0;pos<chars.length;pos+=38)
                            pages.get(b.page()-1).add(new String(chars,pos,Math.min(38,chars.length-pos)));
                    }
                }
                for (var lines : pages) {
                    for(int offset=0;offset<Math.max(1,lines.size());offset+=14) {
                        PdfPages.check(show.getSlides().size()<600,"文字过多，请分段转换");
                        var slide=show.createSlide();
                        for(int i=offset;i<Math.min(lines.size(),offset+14);i++) {
                            var box=slide.createTextBox();
                            box.setAnchor(new Rectangle2D.Double(40,34+(i-offset)*34,880,34));
                            var run=box.setText(lines.get(i));
                            run.setFontFamily("Microsoft YaHei");
                            run.setFontSize(20.);
                            run.setFontColor(new Color(26,40,66));
                        }
                    }
                }
            }
            var bytes=new ByteArrayOutputStream();
            show.write(bytes);
            return bytes.toByteArray();
        }
    }
}
