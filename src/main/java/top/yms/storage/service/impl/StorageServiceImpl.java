package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import top.yms.storage.component.IdWorker;
import top.yms.storage.config.StorageProperties;
import top.yms.storage.constants.StorageConstants;
import top.yms.storage.em.MsgCd;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.DeleteResp;
import top.yms.storage.entity.FileMetaEntity;
import top.yms.storage.entity.FileMetaVo;
import top.yms.storage.entity.UploadResp;
import top.yms.storage.mapper.FileMetaMapper;
import top.yms.storage.service.StorageService;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class StorageServiceImpl implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(StorageServiceImpl.class);
    private static final int HASH_LEN = 800;
    private static final int BUFFER_SIZE = 8192;

    private final StorageProperties properties;
    private final FileMetaMapper fileMetaMapper;
    private final IdWorker idWorker;
    private final AtomicInteger seqNum = new AtomicInteger(0);

    public StorageServiceImpl(StorageProperties properties, FileMetaMapper fileMetaMapper, IdWorker idWorker) {
        this.properties = properties;
        this.fileMetaMapper = fileMetaMapper;
        this.idWorker = idWorker;
    }

    @Override
    public BaseResponse<UploadResp> storage(MultipartFile filePart, HttpServletRequest request) {
        String filename = StringUtils.hasText(filePart.getOriginalFilename())
                ? filePart.getOriginalFilename() : "unnamed";
        long id = idWorker.nextId();
        String fileId = String.valueOf(id);
        String finalFileName = id + "_" + filename;
        String fileType = resolveContentType(filePart, filename);

        String root = properties.getBasePath();
        String strategy = properties.getWriteStrategy();
        String relativePath;
        Path dirPath;
        if (StorageConstants.HASH_STRATEGY.equals(strategy) || StorageConstants.RING_STRATEGY.equals(strategy)) {
            int bucket = StorageConstants.RING_STRATEGY.equals(strategy)
                    ? getRingHashBucket() : Math.floorMod(filename.hashCode(), HASH_LEN);
            String hashDir = String.format("hash3/%03d", bucket);
            dirPath = Paths.get(root, hashDir);
            relativePath = hashDir + "/" + finalFileName;
        } else {
            String datePath = LocalDate.now().toString().replace("-", "/");
            dirPath = Paths.get(root, datePath);
            relativePath = datePath + "/" + finalFileName;
        }

        Path filePath = dirPath.resolve(finalFileName);
        MessageDigest md5Digest = newMd5Digest();
        long size = writeToDisk(filePart, filePath, md5Digest);

        FileMetaEntity meta = new FileMetaEntity();
        meta.setName(filename);
        meta.setPath(relativePath);
        meta.setFileId(fileId);
        meta.setSize(size);
        meta.setType(fileType);
        meta.setCreateTime(LocalDateTime.now());
        meta.setMd5(bytesToHex(md5Digest.digest()));
        meta.setSysId((String) request.getAttribute(StorageConstants.ATTR_SYS_ID));
        fileMetaMapper.insert(meta);

        String urlPrefix = normalizeBaseUrl(properties.getBaseUrl());
        UploadResp resp = new UploadResp();
        resp.setFileId(fileId);
        resp.setViewUrl(urlPrefix + "preview/" + fileId);
        resp.setDownloadUrl(urlPrefix + "download/" + fileId);
        log.info("upload success, fileId={}, name={}, size={}, path={}", fileId, filename, size, relativePath);
        return new BaseResponse<>(MsgCd.SUCCESS, resp);
    }

    @Override
    public ResponseEntity<Resource> download(String fileId) {
        return fileResponse(fileId, true);
    }

    @Override
    public ResponseEntity<Resource> preview(String fileId) {
        return fileResponse(fileId, false);
    }

    @Override
    public BaseResponse<DeleteResp> delete(String fileId) {
        FileMetaEntity meta = findByFileId(fileId);
        if (meta == null) {
            return BaseResponse.failed(new DeleteResp(fileId));
        }
        Path filePath = Paths.get(properties.getBasePath(), meta.getPath());
        try {
            Files.deleteIfExists(filePath);
        } catch (IOException e) {
            log.error("delete file error, fileId={}, path={}", fileId, filePath, e);
            throw new RuntimeException("delete file error", e);
        }
        fileMetaMapper.deleteById(meta.getId());
        log.info("delete success, fileId={}", fileId);
        return BaseResponse.success(new DeleteResp(fileId));
    }

    @Override
    public BaseResponse<FileMetaVo> getFileMeta(String fileId) {
        FileMetaEntity meta = findByFileId(fileId);
        if (meta == null) {
            return new BaseResponse<>(MsgCd.FAILED, new FileMetaVo());
        }
        FileMetaVo vo = new FileMetaVo();
        BeanUtils.copyProperties(meta, vo);
        vo.setAbsolutePath(Paths.get(properties.getBasePath(), meta.getPath()).toString());
        return new BaseResponse<>(MsgCd.SUCCESS, vo);
    }

    private ResponseEntity<Resource> fileResponse(String fileId, boolean attachment) {
        FileMetaEntity meta = findByFileId(fileId);
        if (meta == null) {
            return ResponseEntity.notFound().build();
        }
        Path filePath = Paths.get(properties.getBasePath(), meta.getPath());
        if (!Files.exists(filePath)) {
            log.warn("file not found on disk, fileId={}, path={}", fileId, filePath);
            return ResponseEntity.notFound().build();
        }
        Resource resource = new FileSystemResource(filePath);
        MediaType mediaType = parseMediaType(meta.getType());
        long contentLength;
        try {
            contentLength = resource.contentLength();
        } catch (IOException e) {
            return ResponseEntity.notFound().build();
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(contentLength);
        if (attachment) {
            builder.header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"" + String.valueOf(meta.getName()).replace("\"", "'") + "\"");
        }
        return builder.body(resource);
    }

    private FileMetaEntity findByFileId(String fileId) {
        return fileMetaMapper.selectOne(
                new LambdaQueryWrapper<FileMetaEntity>()
                        .eq(FileMetaEntity::getFileId, fileId)
                        .last("LIMIT 1"));
    }

    private String resolveContentType(MultipartFile filePart, String filename) {
        String contentType = filePart.getContentType();
        if (StringUtils.hasText(contentType)) {
            return contentType;
        }
        try {
            String guessed = Files.probeContentType(Paths.get(filename));
            if (StringUtils.hasText(guessed)) {
                return guessed;
            }
        } catch (Exception e) {
            log.warn("probe content type error, filename={}", filename, e);
        }
        return MediaType.APPLICATION_OCTET_STREAM_VALUE;
    }

    private MediaType parseMediaType(String raw) {
        try {
            return StringUtils.hasText(raw) ? MediaType.parseMediaType(raw) : MediaType.APPLICATION_OCTET_STREAM;
        } catch (Exception e) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }

    /** 流式落盘并计算 MD5，避免大文件一次性进内存 */
    private long writeToDisk(MultipartFile filePart, Path filePath, MessageDigest md5Digest) {
        try {
            Files.createDirectories(filePath.getParent());
            long total = 0;
            byte[] buffer = new byte[BUFFER_SIZE];
            try (InputStream in = filePart.getInputStream();
                 OutputStream out = Files.newOutputStream(filePath,
                         StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                int len;
                while ((len = in.read(buffer)) != -1) {
                    out.write(buffer, 0, len);
                    md5Digest.update(buffer, 0, len);
                    total += len;
                }
            }
            return total;
        } catch (IOException e) {
            log.error("write file error, path={}", filePath, e);
            throw new RuntimeException("write file error", e);
        }
    }

    private MessageDigest newMd5Digest() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 not available", e);
        }
    }

    private String bytesToHex(byte[] hash) {
        StringBuilder sb = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            String hex = Integer.toHexString(0xff & b);
            if (hex.length() == 1) {
                sb.append('0');
            }
            sb.append(hex);
        }
        return sb.toString();
    }

    /** 环形 000-799 */
    private int getRingHashBucket() {
        return Math.floorMod(seqNum.getAndIncrement(), HASH_LEN);
    }

    private String normalizeBaseUrl(String baseUrl) {
        if (!StringUtils.hasText(baseUrl)) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
    }
}
