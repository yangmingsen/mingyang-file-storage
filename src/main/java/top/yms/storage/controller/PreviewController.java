package top.yms.storage.controller;

import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import top.yms.storage.entity.BaseResponse;
import top.yms.storage.entity.admin.PreviewTextVo;
import top.yms.storage.service.PreviewService;

/** 在线预览与缩略图接口（免鉴权，与 download/preview 同级） */
@RestController
@RequestMapping("/file/storage")
public class PreviewController {

    private final PreviewService previewService;

    public PreviewController(PreviewService previewService) {
        this.previewService = previewService;
    }

    @GetMapping("/thumbnail/{id}")
    public ResponseEntity<Resource> thumbnail(@PathVariable String id,
                                              @RequestParam(defaultValue = "240") int size) {
        return previewService.thumbnail(id, size);
    }

    @GetMapping("/preview-text/{id}")
    public BaseResponse<PreviewTextVo> previewText(@PathVariable String id) {
        return BaseResponse.success(previewService.previewText(id));
    }
}
