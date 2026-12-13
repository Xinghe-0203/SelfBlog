package com.selfblog.utils;

import com.selfblog.common.exception.BusinessException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内的设备登记与撤销。只保存令牌摘要和到期时间，不保存可直接使用的凭据。
 * 每个用户的登记、轮换、登出通过 compute 串行提交；数据库校验和签发都在锁外。
 * 重启后仍靠 JWT 签名、有效期、角色和凭据版本校验，首次成功刷新重新登记设备。
 */
final class DeviceSessions {
    private static final int MAX_DEVICES = 10;
    private final ConcurrentHashMap<String, Long> revoked = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, List<Device>> devices = new ConcurrentHashMap<>();

    record TokenRef(String key, long expiresAt) {
        static TokenRef of(String token, long expiresAt) {
            return new TokenRef(keyOf(token), expiresAt);
        }
    }

    private record Device(TokenRef access, TokenRef refresh) {
        boolean expired(long now) {
            return access.expiresAt() <= now && (refresh == null || refresh.expiresAt() <= now);
        }
    }

    static String keyOf(String token) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", e);
        }
    }

    boolean isRevoked(String token) {
        return revoked.containsKey(keyOf(token));
    }

    boolean revoke(TokenRef token) {
        return token != null && token.expiresAt() > System.currentTimeMillis()
                && revoked.putIfAbsent(token.key(), token.expiresAt()) == null;
    }

    /** 登录追加；刷新原位替换，不多占设备名额或改变最早登录顺序。 */
    void register(Long userId, TokenRef access, TokenRef refresh, TokenRef previousRefresh) {
        devices.compute(userId, (id, previous) -> {
            List<Device> active = activeDevices(previous);
            if (previousRefresh != null) {
                if (!revoke(previousRefresh)) {
                    throw new BusinessException(401, "刷新Token已过期或已撤销");
                }
                for (int i = 0; i < active.size(); i++) {
                    Device device = active.get(i);
                    if (previousRefresh.equals(device.refresh())) {
                        if (access != null) {
                            revoke(device.access());
                        }
                        active.set(i, new Device(access == null ? device.access() : access, refresh));
                        return List.copyOf(active);
                    }
                }
            }
            // 兼容仅轮换刷新令牌的工具方法：未登记且没有访问令牌时不创建虚拟设备。
            if (access != null && active.stream().noneMatch(device -> device.access().equals(access))) {
                active.add(new Device(access, refresh));
                if (active.size() > MAX_DEVICES) {
                    revokePair(active.removeFirst());
                }
            }
            return active.isEmpty() ? null : List.copyOf(active);
        });
    }

    void logout(Long userId, TokenRef access, boolean keepCurrent) {
        devices.compute(userId, (id, previous) -> {
            List<Device> active = activeDevices(previous);
            // 两种登出都必须在与轮换相同的临界区复核。旧访问令牌已不再对应登记的设备，
            // 不能把未撤销新令牌对的操作报告为成功，也不能误删其他会话。
            if (access != null && (access.expiresAt() <= System.currentTimeMillis()
                    || revoked.containsKey(access.key()))) {
                throw new BusinessException(401, "当前会话已更新，请重试");
            }
            if (!keepCurrent) {
                revoke(access);
            }
            active.removeIf(device -> {
                boolean current = access != null && device.access().key().equals(access.key());
                if (current == keepCurrent) {
                    return false;
                }
                revokePair(device);
                return true;
            });
            return active.isEmpty() ? null : List.copyOf(active);
        });
    }

    private void revokePair(Device device) {
        revoke(device.access());
        revoke(device.refresh());
    }

    private List<Device> activeDevices(List<Device> previous) {
        List<Device> active = previous == null ? new ArrayList<>() : new ArrayList<>(previous);
        long now = System.currentTimeMillis();
        active.removeIf(device -> device.expired(now));
        return active;
    }

    int count(Long userId) {
        return activeDevices(devices.get(userId)).size();
    }

    /** 由已有定时任务清理，不在请求线程全表扫描撤销记录。 */
    void cleanExpired() {
        long now = System.currentTimeMillis();
        revoked.entrySet().removeIf(entry -> entry.getValue() <= now);
        devices.keySet().forEach(userId -> devices.computeIfPresent(userId, (id, previous) -> {
            List<Device> active = activeDevices(previous);
            return active.isEmpty() ? null : List.copyOf(active);
        }));
    }
}
