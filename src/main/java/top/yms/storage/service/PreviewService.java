package top.yms.storage.service;

import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import top.yms.storage.entity.admin.PreviewTextVo;

/** 在线预览与缩略图服务 */
public interface PreviewService {

    /** 图片/PDF 缩略图；不支持的类型返回 415 */
    ResponseEntity<Resource> thumbnail(String fileId, int size);

    /** 纯文本 / PDF / Office 文档内容抽取预览 */
    PreviewTextVo previewText(String fileId);
}
