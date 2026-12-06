package com.unseenletter.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.unseenletter.entity.AdminMfaFactor;
import com.unseenletter.entity.AdminRecoveryCode;
import com.unseenletter.mapper.AdminMfaFactorMapper;
import com.unseenletter.mapper.AdminRecoveryCodeMapper;
import com.unseenletter.util.TotpUtil;
import org.jasypt.encryption.StringEncryptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 二次验证因子与恢复码的业务逻辑。
 */
@Service
public class MfaService {

    private static final Logger logger = LoggerFactory.getLogger(MfaService.class);

    private final AdminMfaFactorMapper factorMapper;
    private final AdminRecoveryCodeMapper recoveryMapper;
    private final StringEncryptor stringEncryptor;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    @Value("${admin.mfa.totp-window:1}")
    private int totpWindow;

    public MfaService(AdminMfaFactorMapper factorMapper,
                      AdminRecoveryCodeMapper recoveryMapper,
                      StringEncryptor stringEncryptor) {
        this.factorMapper = factorMapper;
        this.recoveryMapper = recoveryMapper;
        this.stringEncryptor = stringEncryptor;
    }

    public List<AdminMfaFactor> listFactors() {
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.orderByAsc(AdminMfaFactor::getId);
        return factorMapper.selectList(wrapper);
    }

    public long countEnabled() {
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getEnabled, 1);
        Long count = factorMapper.selectCount(wrapper);
        return count == null ? 0 : count;
    }

    public long countEnabledByType(String type) {
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getEnabled, 1)
                .eq(AdminMfaFactor::getType, type);
        Long count = factorMapper.selectCount(wrapper);
        return count == null ? 0 : count;
    }

    /** 清理超过 30 分钟未确认的废弃 TOTP 草稿 */
    public void cleanupStaleUnconfirmedTotp() {
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getEnabled, 0)
                .eq(AdminMfaFactor::getType, AdminMfaFactor.TYPE_TOTP)
                .lt(AdminMfaFactor::getCreatedAt, LocalDateTime.now().minusMinutes(30));
        factorMapper.delete(wrapper);
    }

    /** 创建待确认的 TOTP 因子，返回明文密钥（仅用于展示一次） */
    public AdminMfaFactor createTotp(String name) {
        String secret = TotpUtil.generateSecret();
        AdminMfaFactor factor = new AdminMfaFactor();
        factor.setType(AdminMfaFactor.TYPE_TOTP);
        factor.setName(name == null || name.isBlank() ? "身份验证器" : name.trim());
        factor.setSecretEnc(stringEncryptor.encrypt(secret));
        factor.setEnabled(0);
        factor.setSignCount(0L);
        factor.setCreatedAt(LocalDateTime.now());
        factorMapper.insert(factor);
        factor.setSecretEnc(secret);
        return factor;
    }

    /** 确认 TOTP：验证 6 位码通过后启用 */
    public boolean confirmTotp(Long id, String code) {
        AdminMfaFactor factor = factorMapper.selectById(id);
        if (factor == null || !AdminMfaFactor.TYPE_TOTP.equals(factor.getType())) {
            return false;
        }
        String secret = decrypt(factor.getSecretEnc());
        long step = TotpUtil.verifyStep(secret, code, totpWindow, -1);
        if (step < 0) {
            return false;
        }
        factor.setEnabled(1);
        factor.setLastTotpStep(step);
        factor.setLastUsedAt(LocalDateTime.now());
        factorMapper.updateById(factor);
        return true;
    }

    /** 校验任意一个已启用的 TOTP 因子，通过后记录时间步防重放 */
    public boolean verifyTotp(String code) {
        LambdaQueryWrapper<AdminMfaFactor> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(AdminMfaFactor::getEnabled, 1)
                .eq(AdminMfaFactor::getType, AdminMfaFactor.TYPE_TOTP);
        List<AdminMfaFactor> factors = factorMapper.selectList(wrapper);
        for (AdminMfaFactor factor : factors) {
            String secret = decrypt(factor.getSecretEnc());
            if (secret == null) {
                continue;
            }
            long last = factor.getLastTotpStep() == null ? -1 : factor.getLastTotpStep();
            long step = TotpUtil.verifyStep(secret, code, totpWindow, last);
            if (step > 0) {
                factor.setLastTotpStep(step);
                factor.setLastUsedAt(LocalDateTime.now());
                factorMapper.updateById(factor);
                return true;
            }
        }
        return false;
    }

    public AdminMfaFactor findById(Long id) {
        return factorMapper.selectById(id);
    }

    public void deleteFactor(Long id) {
        factorMapper.deleteById(id);
    }

    @Transactional
    public List<String> regenerateRecoveryCodes(int count) {
        recoveryMapper.delete(null);
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String code = TotpUtil.generateRecoveryCode();
            codes.add(code);
            AdminRecoveryCode record = new AdminRecoveryCode();
            record.setCodeHash(encoder.encode(normalize(code)));
            record.setCreatedAt(LocalDateTime.now());
            recoveryMapper.insert(record);
        }
        return codes;
    }

    public long countUnusedRecoveryCodes() {
        LambdaQueryWrapper<AdminRecoveryCode> wrapper = new LambdaQueryWrapper<>();
        wrapper.isNull(AdminRecoveryCode::getUsedAt);
        Long count = recoveryMapper.selectCount(wrapper);
        return count == null ? 0 : count;
    }

    /** 消费一个恢复码，成功即作废 */
    @Transactional
    public boolean consumeRecoveryCode(String code) {
        String normalized = normalize(code);
        if (normalized.isEmpty()) {
            return false;
        }
        LambdaQueryWrapper<AdminRecoveryCode> wrapper = new LambdaQueryWrapper<>();
        wrapper.isNull(AdminRecoveryCode::getUsedAt);
        List<AdminRecoveryCode> codes = recoveryMapper.selectList(wrapper);
        for (AdminRecoveryCode record : codes) {
            if (encoder.matches(normalized, record.getCodeHash())) {
                record.setUsedAt(LocalDateTime.now());
                recoveryMapper.updateById(record);
                return true;
            }
        }
        return false;
    }

    private String normalize(String code) {
        if (code == null) {
            return "";
        }
        return code.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }

    private String decrypt(String cipher) {
        try {
            return stringEncryptor.decrypt(cipher);
        } catch (Exception e) {
            logger.error("TOTP secret decrypt failed: {}", e.getMessage());
            return null;
        }
    }
}
