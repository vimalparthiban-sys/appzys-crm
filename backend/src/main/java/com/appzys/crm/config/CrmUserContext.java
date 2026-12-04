package com.appzys.crm.config;

/**
 * Thread-local holder for the currently authenticated CRM actor (team member or AI assistant)
 * so entities like Activity can automatically record who performed an action.
 */
public final class CrmUserContext {

    public record UserInfo(String memberId, String memberName) {}

    private static final ThreadLocal<UserInfo> CURRENT = new ThreadLocal<>();

    private CrmUserContext() {}

    public static void set(String memberId, String memberName) {
        if (memberId != null || memberName != null) {
            CURRENT.set(new UserInfo(memberId, memberName));
        }
    }

    public static UserInfo get() {
        return CURRENT.get();
    }

    public static void clear() {
        CURRENT.remove();
    }
}
