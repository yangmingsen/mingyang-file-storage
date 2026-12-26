package top.yms.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import top.yms.storage.entity.UploadSessionEntity;

@Mapper
public interface UploadSessionMapper extends BaseMapper<UploadSessionEntity> {
}
