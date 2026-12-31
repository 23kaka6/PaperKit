package com.torchv.documentintelligence.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.torchv.documentintelligence.config.OcrProperties.Mode;
import com.torchv.documentintelligence.domain.DocumentBuilder;
import com.torchv.documentintelligence.infrastructure.DocumentParser;
import com.torchv.documentintelligence.infrastructure.ocr.OcrService;
import com.torchv.documentintelligence.infrastructure.pdf.PdfDocumentLoader;
import com.torchv.documentintelligence.tools.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/tools")
public class ToolsController {
    private final DocumentParser parser;
    private final OfficePdf office;
    private final ObjectMapper json;
    private static final Map<String,String> MIME = Map.of(
            "pdf","application/pdf","md","text/markdown;charset=UTF-8","zip","application/zip",
            "docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation",
            "xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    public ToolsController(DocumentParser parser, OfficePdf office, ObjectMapper json) {
        this.parser=parser; this.office=office; this.json=json;
    }

    @GetMapping("/status")
    public Map<String,Object> status() {
        return Map.of("office",office.available(),"maxFileMB",10);
    }

    @PostMapping("/convert")
    public ResponseEntity<byte[]> convert(@RequestPart("file") MultipartFile file, @RequestParam String target,
            @RequestParam(defaultValue="auto") String ocr,
            @RequestParam(defaultValue="layout") String word,
            @RequestParam(defaultValue="layout") String slides) throws IOException {
        String name=file.getOriginalFilename();
        PdfPages.check(name!=null && !file.isEmpty(), "请选择非空文件");
        byte[] data=file.getBytes();
        PdfPages.check(List.of("auto","off","force").contains(ocr), "OCR 参数无效");
        if ("pdf".equals(target)) {
            var source=parser.parse(data,name,file.getContentType(),Mode.OFF);
            PdfPages.check(!"pdf".equals(source.format()), "请使用 PDF 编辑工具");
            if (!"txt".equals(source.format()) && office.available())
                return download(office.convert(data,source.format()),target);
            return download(TextPdf.render(source.markdown()),target);
        }
        PdfPages.check(List.of("md","docx","pptx","xlsx").contains(target),"不支持的输出格式");
        PdfPages.check(List.of("layout","text").contains(slides), "幻灯片模式无效");
        if ("pptx".equals(target) && "layout".equals(slides))
            return download(DocumentExports.slides(data,null),target);
        var source=parser.parse(data,name,file.getContentType(),Mode.valueOf(ocr.toUpperCase(Locale.ROOT)));
        PdfPages.check("pdf".equals(source.format()),"请输入 PDF 文件");
        PdfPages.check(!source.blocks().isEmpty(),"未发现文字，请开启 OCR 或检查原文件");
        byte[] result=switch(target) {
            case "md" -> source.markdown().getBytes(StandardCharsets.UTF_8);
            case "docx" -> WordExport.convert(data,source,word,"force".equals(ocr));
            case "xlsx" -> DocumentExports.excel(source);
            case "pptx" -> DocumentExports.slides(data,source);
            default -> throw new IllegalArgumentException("目标格式错误");
        };
        return download(result,target);
    }

    @PostMapping("/thumbnails")
    public ResponseEntity<List<String>> thumbnails(@RequestPart("file") MultipartFile file,
            @RequestParam int start,@RequestParam(defaultValue="10") int count) throws IOException {
        try(var pdf=PdfDocumentLoader.open(file.getBytes(),"")){
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Pages",String.valueOf(pdf.getNumberOfPages()))
                    .body(PdfPages.thumbnails(pdf,start,count));
        }
    }

    @PostMapping("/text")
    public ResponseEntity<List<PdfTextEditor.Area>> text(@RequestPart("file") MultipartFile file,
            @RequestParam int page) throws IOException {
        try(var pdf=PdfDocumentLoader.open(file.getBytes(),"")){
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(PdfTextEditor.read(pdf,page).areas());
        }
    }

    @PostMapping("/compose")
    public ResponseEntity<?> compose(@RequestPart("file") MultipartFile file,@RequestParam int page,
            @RequestParam(defaultValue="[]") String flow) throws IOException {
        var edits=json.readValue(flow,PdfFlow.Edit[].class);
        PdfPages.check(edits!=null,"缺少编辑信息");
        try(var pdf=PdfDocumentLoader.open(file.getBytes(),"")){
            int count=pdf.getNumberOfPages();
            var result=PdfPages.compose(pdf,page,java.util.Arrays.asList(edits));
            var first=result.pages().get(0);
            var box=first.getCropBox();
            int index=page==0?count+1:page;
            var images=new java.util.ArrayList<String>();
            for(int i=0;i<result.pages().size();i++)
                images.add(java.util.Base64.getEncoder().encodeToString(PdfPages.preview(pdf,index+i)));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("blocks",result.blocks(),
                    "images",images,"width",box.getWidth(),"height",box.getHeight(),"rotation",first.getRotation(),"count",count));
        }
    }

    @PostMapping("/preview")
    public ResponseEntity<byte[]> preview(@RequestPart("file") MultipartFile file, @RequestParam(defaultValue="1") int page,
            @RequestParam(defaultValue="[]") String changes)
            throws IOException {
        try(var pdf=PdfDocumentLoader.open(file.getBytes(),"")) {
            var edits=json.readValue(changes,PdfTextEditor.Change[].class);
            PdfPages.check(edits!=null,"缺少编辑信息");
            PdfPages.previewChanges(pdf,page,java.util.Arrays.asList(edits));
            var png=PdfPages.preview(pdf,page);
            var original=pdf.getPage(page-1);
            var box=original.getCropBox();
            boolean rotated=original.getRotation()%180!=0;
            return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG).cacheControl(CacheControl.noStore())
                    .header("X-Rotation",Integer.toString(original.getRotation()))
                    .header("X-Page-Width",Float.toString(rotated?box.getHeight():box.getWidth()))
                    .header("X-Page-Height",Float.toString(rotated?box.getWidth():box.getHeight()))
                    .header("X-Pages",String.valueOf(pdf.getNumberOfPages())).body(png);
        }
    }

    @PostMapping("/merge")
    public ResponseEntity<byte[]> merge(@RequestPart("files") List<MultipartFile> files) throws IOException {
        return download(PdfPages.merge(files),"pdf");
    }

    @PostMapping("/edit")
    public ResponseEntity<byte[]> edit(@RequestPart("file") MultipartFile file, @RequestParam String pages) throws IOException {
        var plan=json.readValue(pages,PdfPages.Page[].class);
        PdfPages.check(plan!=null,"缺少页面信息");
        var original=file.getBytes();
        try(var pdf=PdfDocumentLoader.open(original,"")) {
            boolean unchanged=plan.length>0 && plan.length==pdf.getNumberOfPages();
            for(int i=0;unchanged && i<plan.length;i++){
                var p=plan[i];
                unchanged=p!=null && p.page()==i+1 && p.rotation()==0 && (p.marks()==null||p.marks().isEmpty())
                        && (p.changes()==null||p.changes().isEmpty()) && (p.flow()==null||p.flow().isEmpty());
            }
            if(unchanged)return download(original,"pdf");
            return download(PdfPages.edit(pdf,java.util.Arrays.asList(plan)),"pdf");
        }
    }

    @PostMapping("/split")
    public ResponseEntity<byte[]> split(@RequestPart("file") MultipartFile file, @RequestParam String ranges,
            @RequestParam(defaultValue="false") boolean combine) throws IOException {
        var plan=json.readValue(ranges,PdfPages.Range[].class);
        PdfPages.check(plan!=null,"缺少页码");
        try(var pdf=PdfDocumentLoader.open(file.getBytes(),"")) {
            if(combine)return download(PdfPages.extract(pdf,java.util.Arrays.asList(plan)),"pdf");
            return download(PdfPages.split(pdf,java.util.Arrays.asList(plan)),plan.length==1?"pdf":"zip");
        }
    }

    private ResponseEntity<byte[]> download(byte[] bytes,String type) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(MIME.get(type)))
                .header("Content-Disposition","attachment; filename=\"document."+type+"\"")
                .cacheControl(CacheControl.noStore()).body(bytes);
    }

    @ExceptionHandler({IOException.class,IllegalArgumentException.class,IllegalStateException.class,
            DocumentParser.UnsupportedFormat.class,DocumentParser.OcrDisabled.class,DocumentBuilder.LimitExceeded.class,
            OcrService.Unavailable.class})
    public ResponseEntity<Map<String,String>> failure(Exception e) {
        boolean busy=e instanceof OcrService.Unavailable || e instanceof IllegalStateException;
        String message = busy ? "转换引擎繁忙或不可用，请稍后重试" : "文件格式错误、已加密或损坏，请检查文件";
        if(e instanceof IllegalArgumentException && e.getMessage()!=null && e.getMessage().matches(".*[一-龥].*"))
            message=e.getMessage();
        if(e instanceof DocumentBuilder.LimitExceeded) message="文件内容过大，请先拆分";
        return ResponseEntity.status(busy?503:400).body(Map.of("message",message));
    }
}
