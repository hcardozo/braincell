package com.braincell.model.view;

/**
 * @param url credentials embedded in the URL are masked; the password is never included
 */
public record DatasourceConfig(
        String file,
        String profile,
        String url,
        String username,
        String driverClassName,
        String ddlAuto,
        String dialect
) {}
