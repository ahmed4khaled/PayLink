package com.paylink.paylink.catalog.infrastructure.jpa;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "billers")
public class BillerEntity {
    @Id
    @Column(name = "biller_id", nullable = false)
    private UUID id;

    @Column(name = "code", nullable = false, length = 64)
    private String code;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected BillerEntity() {
    }

    public static BillerEntity create(UUID id, String code, String displayName) {
        var biller = new BillerEntity();
        biller.id = id;
        biller.code = code;
        biller.displayName = displayName;
        biller.active = true;
        return biller;
    }

    public void updateDetails(String newCode, String newDisplayName) {
        code = newCode;
        displayName = newDisplayName;
    }

    public void setActive(boolean enabled) {
        active = enabled;
    }

    public UUID getId() {
        return id;
    }

    public String getCode() {
        return code;
    }

    public String getDisplayName() {
        return displayName;
    }

    public boolean isActive() {
        return active;
    }
}
