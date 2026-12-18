package com.paylink.foundationfixture;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "foundation_jpa_probe")
public class JpaProbe {

    @Id
    private Integer id;

    @Column(nullable = false, length = 64)
    private String marker;

    protected JpaProbe() {
    }

    JpaProbe(int id, String marker) {
        this.id = id;
        this.marker = marker;
    }

    String marker() {
        return marker;
    }
}
