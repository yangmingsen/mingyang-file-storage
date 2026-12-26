package top.yms.storage.service.impl;

import net.coobird.thumbnailator.Thumbnails;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.hwpf.HWPFDocument;
import org.apache.poi.hwpf.extractor.WordExtractor;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xslf.usermodel.XMLSlideShow;
import org.apache.poi.xslf.usermodel.XSLFSlide;
import org.apache.poi.xslf.usermodel.XSLFShape;
import org.apache.poi.xslf.usermodel.XSLFTextShape;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.admin.PreviewTextVo;
import top.yms.storage.service.PreviewService;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

/**
 * 在线预览实现：
 * - 缩略图：图片用 thumbnailator，PDF 用 pdfbox 渲染首页；结果缓存到 basePath/.thumb/{fileId}_{size}.png
 * - 文本预览：纯文本直接读取、PDF 用 PDFTextStripper、Office 用 POI、其余借助 Tika 探测类型
 */
@Service
public class PreviewServiceImpl implements PreviewService {

    private static final Logger log = LoggerFactory.getLogger(PreviewServiceImpl.class);
    private static final int MAX_TEXT_BYTES = 256 * 1024; // 文本预览最多 256KB
    private static final int MAX_TEXT_CHARS = 20000;
    private static final int MAX_PDF_PAGES = 5;

    private final StorageProperties properties;
    private final StorageServiceImpl storageService;
    private final Tika tika = new Tika();

    public PreviewServiceImpl(StorageProperties properties, StorageServiceImpl storageService) {
        this.properties = properties;
        this.storageService = storageService;
    }

    @Override
    public ResponseEntity<Resource> thumbnail(String fileId, int size) {
        int s = Math.min(Math.max(size, 32), 800);
        FileMetaEntity meta = storageService.findActiveByFileId(fileId);
        if (meta == null) return ResponseEntity.notFound().build();
        Path filePath = Paths.get(properties.getBasePath(), meta.getPath());
        if (!Files.exists(filePath)) return ResponseEntity.notFound().build();

        Path cache = Paths.get(properties.getBasePath(), ".thumb", fileId + "_" + s + ".png");
        try {
            if (!Files.exists(cache)) {
                BufferedImage image = renderThumbnail(filePath, meta.getType(), s);
                if (image == null) {
                    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).build();
                }
                Files.createDirectories(cache.getParent());
                ImageIO.write(image, "png", cache.toFile());
            }
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .header("Cache-Control", "public, max-age=86400")
                    .body(new FileSystemResource(cache));
        } catch (Exception e) {
            log.warn("thumbnail error, fileId={}, path={}", fileId, filePath, e);
            return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).build();
        }
    }

    private BufferedImage renderThumbnail(Path filePath, String declaredType, int size) throws Exception {
        String type = StringUtils.hasText(declaredType) ? declaredType.toLowerCase(Locale.ROOT) : "";
        String detected = tika.detect(filePath.toFile());
        if (type.startsWith("image/") || detected.startsWith("image/")) {
            BufferedImage src = ImageIO.read(filePath.toFile());
            if (src == null) return null;
            return Thumbnails.of(src).size(size, size).outputFormat("png").asBufferedImage();
        }
        if (type.contains("pdf") || "application/pdf".equals(detected)) {
            try (PDDocument doc = PDDocument.load(filePath.toFile())) {
                if (doc.getNumberOfPages() == 0) return null;
                PDFRenderer renderer = new PDFRenderer(doc);
                BufferedImage page = renderer.renderImageWithDPI(0, 96);
                return scaleToFit(page, size);
            }
        }
        return null;
    }

    private BufferedImage scaleToFit(BufferedImage src, int size) {
        double ratio = Math.min((double) size / src.getWidth(), (double) size / src.getHeight());
        int w = Math.max(1, (int) (src.getWidth() * ratio));
        int h = Math.max(1, (int) (src.getHeight() * ratio));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    @Override
    public PreviewTextVo previewText(String fileId) {
        PreviewTextVo vo = new PreviewTextVo();
        FileMetaEntity meta = storageService.findActiveByFileId(fileId);
        if (meta == null) return vo;
        vo.setFileId(fileId);
        vo.setName(meta.getName());
        vo.setType(meta.getType());
        Path filePath = Paths.get(properties.getBasePath(), meta.getPath());
        if (!Files.exists(filePath)) return vo;

        String type = StringUtils.hasText(meta.getType()) ? meta.getType().toLowerCase(Locale.ROOT) : "";
        String lowerName = String.valueOf(meta.getName()).toLowerCase(Locale.ROOT);
        try {
            String content;
            if (isPlainText(type, lowerName)) {
                content = readTextHead(filePath);
            } else if (type.contains("pdf") || lowerName.endsWith(".pdf")) {
                content = extractPdfText(filePath);
            } else if (lowerName.endsWith(".docx")) {
                content = extractDocxText(filePath);
            } else if (lowerName.endsWith(".doc")) {
                content = extractDocText(filePath);
            } else if (lowerName.endsWith(".xlsx")) {
                content = extractXlsxText(filePath);
            } else if (lowerName.endsWith(".xls")) {
                content = extractXlsText(filePath);
            } else if (lowerName.endsWith(".pptx")) {
                content = extractPptxText(filePath);
            } else {
                vo.setSupported(false);
                return vo;
            }
            boolean truncated = content.length() > MAX_TEXT_CHARS;
            vo.setContent(truncated ? content.substring(0, MAX_TEXT_CHARS) : content);
            vo.setTruncated(truncated);
            vo.setSupported(true);
        } catch (Exception e) {
            log.warn("preview text error, fileId={}, path={}", fileId, filePath, e);
            vo.setSupported(false);
            vo.setContent("（内容解析失败，请下载查看）");
        }
        return vo;
    }

    private boolean isPlainText(String type, String name) {
        if (type.startsWith("text/") || type.contains("json") || type.contains("xml")
                || type.contains("javascript") || type.contains("csv")) {
            return true;
        }
        return name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".json")
                || name.endsWith(".xml") || name.endsWith(".csv") || name.endsWith(".log")
                || name.endsWith(".sql") || name.endsWith(".java") || name.endsWith(".js")
                || name.endsWith(".css") || name.endsWith(".html") || name.endsWith(".yml")
                || name.endsWith(".yaml") || name.endsWith(".properties");
    }

    private String readTextHead(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath)) {
            byte[] buf = new byte[MAX_TEXT_BYTES];
            int n = in.read(buf);
            return n <= 0 ? "" : new String(buf, 0, n, StandardCharsets.UTF_8);
        }
    }

    private String extractPdfText(Path filePath) throws Exception {
        try (PDDocument doc = PDDocument.load(filePath.toFile())) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(Math.min(doc.getNumberOfPages(), MAX_PDF_PAGES));
            return stripper.getText(doc);
        }
    }

    private String extractDocxText(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath); XWPFDocument doc = new XWPFDocument(in)) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) {
                sb.append(p.getText()).append('\n');
            }
            return sb.toString();
        }
    }

    private String extractDocText(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath); HWPFDocument doc = new HWPFDocument(in)) {
            return new WordExtractor(doc).getText();
        }
    }

    private String extractXlsxText(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath); Workbook wb = new XSSFWorkbook(in)) {
            return extractSheetText(wb);
        }
    }

    private String extractXlsText(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath); Workbook wb = new HSSFWorkbook(in)) {
            return extractSheetText(wb);
        }
    }

    private String extractSheetText(Workbook wb) {
        StringBuilder sb = new StringBuilder();
        int sheets = Math.min(wb.getNumberOfSheets(), 5);
        for (int i = 0; i < sheets; i++) {
            Sheet sheet = wb.getSheetAt(i);
            sb.append("== ").append(sheet.getSheetName()).append(" ==\n");
            int rows = Math.min(sheet.getPhysicalNumberOfRows(), 200);
            for (int r = 0; r <= sheet.getLastRowNum() && r < rows; r++) {
                Row row = sheet.getRow(r);
                if (row == null) continue;
                for (Cell cell : row) {
                    String val = cell.toString().trim();
                    if (!val.isEmpty()) sb.append(val).append("  ");
                }
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    private String extractPptxText(Path filePath) throws Exception {
        try (InputStream in = Files.newInputStream(filePath); XMLSlideShow ppt = new XMLSlideShow(in)) {
            StringBuilder sb = new StringBuilder();
            List<XSLFSlide> slides = ppt.getSlides();
            for (int i = 0; i < Math.min(slides.size(), 20); i++) {
                sb.append("== 第 ").append(i + 1).append(" 页 ==\n");
                for (XSLFShape shape : slides.get(i).getShapes()) {
                    if (shape instanceof XSLFTextShape) {
                        sb.append(((XSLFTextShape) shape).getText()).append('\n');
                    }
                }
            }
            return sb.toString();
        }
    }
}
