package com.kosh.mcp.ledger;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("kosh.ledger")          // binds kosh.ledger.base-url → baseUrl (kebab-case → camelCase)
public record LedgerClientProperties(URI baseUrl) {
}
