package top.yms.storage.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import top.yms.storage.entity.UploadChunkEntity;

@Mapper
public interface UploadChunkMapper extends BaseMapper<UploadChunkEntity> {
}
