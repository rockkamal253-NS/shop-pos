package com.example.shoppos.audit;

import java.util.Locale;

public enum AuditAction {
    LOGIN_SUCCESS,
    LOGIN_FAILED,
    LOGIN_LIMIT_REACHED,
    USER_CREATED,
    USER_PASSWORD_RESET,
    USER_ENABLED,
    USER_DISABLED,
    PASSWORD_CHANGED,
    LOGIN_CODE_ON,
    LOGIN_CODE_OFF,
    /** The password was right and the code was wrong: somebody may know the password. */
    LOGIN_CODE_FAILED,
    LOGIN_BACKUP_CODE_USED,
    LOGIN_BACKUP_CODES_RENEWED,
    /** Taken out of the cart, or its quantity lowered, before the sale was finished. */
    CART_ITEM_REMOVED,
    CART_CLEARED,
    /** The session ended while items were still in the cart. */
    CART_ABANDONED,
    SALE_DISCOUNTED,
    SALE_VOIDED,
    SALE_RETURNED,
    PRODUCT_CREATED,
    PRODUCT_UPDATED,
    PRODUCT_DELETED,
    STOCK_ADJUSTED,
    SELF_CHECK_FAILED;

    public String label() {
        String lower = name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
