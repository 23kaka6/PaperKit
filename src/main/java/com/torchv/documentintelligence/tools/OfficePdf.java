package com.torchv.documentintelligence.tools;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;

@Component
public class OfficePdf {
    private final Semaphore slots = new Semaphore(2);
    private final Path binary = List.of(System.getenv().getOrDefault("SOFFICE_PATH",""),
            ".runtime/libreoffice/program/soffice.com", "C:/Program Files/LibreOffice/program/soffice.com",
            "/usr/bin/soffice", "/Applications/LibreOffice.app/Contents/MacOS/soffice")
            .stream().filter(p -> !p.isBlank()).map(Path::of).filter(Files::isRegularFile)
            .map(Path::toAbsolutePath).findFirst().orElse(null);

    public boolean available() { return binary != null; }

    public byte[] convert(byte[] data, String format) throws IOException {
        PdfPages.check(List.of("doc","docx","ppt","pptx","xls","xlsx").contains(format), "Office 格式无效");
        if (!slots.tryAcquire()) throw new IllegalStateException("转换任务繁忙，请稍后重试");
        try {
            return render(data, format);
        } finally {
            slots.release();
        }
    }

    private byte[] render(byte[] data, String format) throws IOException {
        Path dir = Files.createTempDirectory("paperkit-");
        try {
            Path input = dir.resolve("document."+format);
            if (format.startsWith("xls")) {
                // Keep columns together but allow long worksheets to paginate vertically.
                try (var book = WorkbookFactory.create(new ByteArrayInputStream(data));
                     var output = Files.newOutputStream(input)) {
                    for (var sheet : book) {
                        sheet.setFitToPage(true);
                        var setup = sheet.getPrintSetup();
                        setup.setFitWidth((short)1);
                        setup.setFitHeight((short)0);
                    }
                    book.write(output);
                }
            } else {
                Files.write(input, data);
            }
            Path result = dir.resolve("document.pdf");
            Process process = new ProcessBuilder(binary.toString(), "-env:UserInstallation="+dir.resolve("profile").toUri(),
                    "--headless","--norestore","--nodefault","--nofirststartwizard","--convert-to","pdf",
                    "--outdir",dir.toString(),input.toString())
                    .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            try {
                if (!process.waitFor(90, TimeUnit.SECONDS)) throw new IllegalStateException("Office 转换超时");
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("转换已中断",ex);
            } finally {
                if (process.isAlive()) {
                    process.descendants().forEach(ProcessHandle::destroyForcibly);
                    process.destroyForcibly();
                }
            }
            PdfPages.check(process.exitValue()==0 && Files.isRegularFile(result), "无法导出 PDF，请检查 Office 文件是否损坏或加密");
            PdfPages.check(Files.size(result) < 150_000_000L, "生成的 PDF 太大，请拆分后再转换");
            return Files.readAllBytes(result);
        } finally {
            try (var paths = Files.walk(dir)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }
}
