package com.paylink.paylink.accounts.application;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Credentials are supplied by the environment and intentionally excluded from string output. */
@ConfigurationProperties(prefix = "paylink.demo.provisioning")
public record DemoPrivilegedProvisioningProperties(PrivilegedAccount admin, PrivilegedAccount support) {
    public record PrivilegedAccount(String phone, String fullName, String password) {
        @Override
        public String toString() {
            return "PrivilegedAccount[phone=redacted, fullName=redacted, password=redacted]";
        }
    }

    @Override
    public String toString() {
        return "DemoPrivilegedProvisioningProperties[admin=redacted, support=redacted]";
    }
}
