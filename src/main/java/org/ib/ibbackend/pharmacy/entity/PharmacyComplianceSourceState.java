package org.ib.ibbackend.pharmacy.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "pharmacy_compliance_source_state")
public class PharmacyComplianceSourceState {
    @Id
    @Column(name = "source_key", length = 64)
    private String sourceKey;

    @Column(name = "last_content_hash", length = 64)
    private String lastContentHash;

    @Column(name = "last_checked_at")
    private Instant lastCheckedAt;

    @Column(name = "last_http_status")
    private Integer lastHttpStatus;

    @Column(name = "last_error", length = 500)
    private String lastError;

    @Column(name = "etag", length = 512)
    private String etag;

    @Column(name = "last_modified_header", length = 256)
    private String lastModifiedHeader;

    @Column(name = "last_changed_at")
    private Instant lastChangedAt;

    public String getSourceKey() { return sourceKey; }
    public void setSourceKey(String sourceKey) { this.sourceKey = sourceKey; }
    public String getLastContentHash() { return lastContentHash; }
    public void setLastContentHash(String lastContentHash) { this.lastContentHash = lastContentHash; }
    public Instant getLastCheckedAt() { return lastCheckedAt; }
    public void setLastCheckedAt(Instant lastCheckedAt) { this.lastCheckedAt = lastCheckedAt; }
    public Integer getLastHttpStatus() { return lastHttpStatus; }
    public void setLastHttpStatus(Integer lastHttpStatus) { this.lastHttpStatus = lastHttpStatus; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public String getEtag() { return etag; }
    public void setEtag(String etag) { this.etag = etag; }
    public String getLastModifiedHeader() { return lastModifiedHeader; }
    public void setLastModifiedHeader(String lastModifiedHeader) { this.lastModifiedHeader = lastModifiedHeader; }
    public Instant getLastChangedAt() { return lastChangedAt; }
    public void setLastChangedAt(Instant lastChangedAt) { this.lastChangedAt = lastChangedAt; }
}
