package top.yms.storage.service;

/**
 * 校验第三方系统令牌。
 */
public interface StorageValidateService {

    /** @return true-鉴权通过 */
    boolean validate(String sysId, String token);
}
