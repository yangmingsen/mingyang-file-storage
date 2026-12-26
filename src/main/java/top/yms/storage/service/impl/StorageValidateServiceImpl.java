package top.yms.storage.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.stereotype.Service;
import top.yms.storage.entity.AuthorizedSystemEntity;
import top.yms.storage.mapper.AuthorizedSystemMapper;
import top.yms.storage.service.StorageValidateService;

import java.util.Objects;

@Service
public class StorageValidateServiceImpl implements StorageValidateService {

    private final AuthorizedSystemMapper authorizedSystemMapper;

    public StorageValidateServiceImpl(AuthorizedSystemMapper authorizedSystemMapper) {
        this.authorizedSystemMapper = authorizedSystemMapper;
    }

    @Override
    public boolean validate(String sysId, String token) {
        // 与旧版一致：仅按 system_id 查询并比对 auth_token，不校验 status / auth_expire_time
        AuthorizedSystemEntity entity = authorizedSystemMapper.selectOne(
                new LambdaQueryWrapper<AuthorizedSystemEntity>()
                        .eq(AuthorizedSystemEntity::getSystemId, sysId)
                        .last("LIMIT 1"));
        return entity != null && Objects.equals(token, entity.getAuthToken());
    }
}
