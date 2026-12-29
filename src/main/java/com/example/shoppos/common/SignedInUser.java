package com.example.shoppos.common;

/** Who is signed in, for packages that must not depend on the {@code user} package (the audit log). */
public interface SignedInUser {

    Long getId();

    String getUsername();
}
