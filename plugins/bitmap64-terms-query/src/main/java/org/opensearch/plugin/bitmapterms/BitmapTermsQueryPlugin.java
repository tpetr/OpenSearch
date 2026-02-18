/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.bitmapterms;

import org.opensearch.plugins.Plugin;
import org.opensearch.plugins.SearchPlugin;

import java.util.List;

import static java.util.Collections.singletonList;

/**
 * Plugin that provides a bitmap_terms query for 64-bit long fields
 * using Roaring64NavigableMap.
 */
public class BitmapTermsQueryPlugin extends Plugin implements SearchPlugin {

    public BitmapTermsQueryPlugin() {}

    @Override
    public List<QuerySpec<?>> getQueries() {
        return singletonList(
            new QuerySpec<>(
                Bitmap64TermsQueryBuilder.NAME,
                Bitmap64TermsQueryBuilder::new,
                Bitmap64TermsQueryBuilder::fromXContent
            )
        );
    }
}
