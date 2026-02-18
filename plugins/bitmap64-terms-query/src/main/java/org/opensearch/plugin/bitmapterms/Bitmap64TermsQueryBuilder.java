/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.bitmapterms;

import org.apache.lucene.search.IndexOrDocValuesQuery;
import org.apache.lucene.search.Query;
import org.opensearch.core.common.io.stream.StreamInput;
import org.opensearch.core.common.io.stream.StreamOutput;
import org.opensearch.core.xcontent.XContentBuilder;
import org.opensearch.core.xcontent.XContentParser;
import org.opensearch.index.mapper.MappedFieldType;
import org.opensearch.index.mapper.NumberFieldMapper;
import org.opensearch.index.query.AbstractQueryBuilder;
import org.opensearch.index.query.QueryShardContext;
import org.opensearch.index.query.QueryShardException;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

import org.roaringbitmap.longlong.Roaring64NavigableMap;

/**
 * A query builder that accepts a base64-encoded 64-bit RoaringBitmap
 * and filters long fields using point values and/or doc values.
 */
public class Bitmap64TermsQueryBuilder extends AbstractQueryBuilder<Bitmap64TermsQueryBuilder> {

    public static final String NAME = "long_bitmap_terms";

    private final String fieldName;
    private final byte[] bitmap;

    public Bitmap64TermsQueryBuilder(String fieldName, byte[] bitmap) {
        if (fieldName == null) {
            throw new IllegalArgumentException("[long_bitmap_terms] requires a field name");
        }
        if (bitmap == null) {
            throw new IllegalArgumentException("[long_bitmap_terms] requires a bitmap");
        }
        this.fieldName = fieldName;
        this.bitmap = bitmap;
    }

    public Bitmap64TermsQueryBuilder(StreamInput in) throws IOException {
        super(in);
        this.fieldName = in.readString();
        this.bitmap = in.readByteArray();
    }

    @Override
    protected void doWriteTo(StreamOutput out) throws IOException {
        out.writeString(fieldName);
        out.writeByteArray(bitmap);
    }

    public String fieldName() {
        return fieldName;
    }

    public byte[] bitmap() {
        return bitmap;
    }

    @Override
    protected void doXContent(XContentBuilder builder, Params params) throws IOException {
        builder.startObject(NAME);
        builder.field("field", fieldName);
        builder.field("bitmap", Base64.getEncoder().encodeToString(bitmap));
        builder.endObject();
    }

    public static Bitmap64TermsQueryBuilder fromXContent(XContentParser parser) throws IOException {
        String fieldName = null;
        byte[] bitmap = null;
        String currentFieldName = null;

        XContentParser.Token token;
        while ((token = parser.nextToken()) != XContentParser.Token.END_OBJECT) {
            if (token == XContentParser.Token.FIELD_NAME) {
                currentFieldName = parser.currentName();
            } else if (token.isValue()) {
                if ("field".equals(currentFieldName)) {
                    fieldName = parser.text();
                } else if ("bitmap".equals(currentFieldName)) {
                    bitmap = Base64.getDecoder().decode(parser.text());
                } else {
                    throw new IllegalArgumentException("Unknown field [" + currentFieldName + "] in [long_bitmap_terms] query");
                }
            }
        }

        if (fieldName == null) {
            throw new IllegalArgumentException("[long_bitmap_terms] requires a [field] parameter");
        }
        if (bitmap == null) {
            throw new IllegalArgumentException("[long_bitmap_terms] requires a [bitmap] parameter");
        }

        return new Bitmap64TermsQueryBuilder(fieldName, bitmap);
    }

    @Override
    protected Query doToQuery(QueryShardContext context) throws IOException {
        MappedFieldType fieldType = context.fieldMapper(fieldName);
        if (fieldType == null) {
            throw new QueryShardException(context, "failed to find field [" + fieldName + "] in mapping");
        }

        if (!(fieldType instanceof NumberFieldMapper.NumberFieldType)) {
            throw new QueryShardException(
                context,
                "field [" + fieldName + "] is not a numeric field, bitmap_terms query requires a numeric field"
            );
        }

        NumberFieldMapper.NumberFieldType numericFieldType = (NumberFieldMapper.NumberFieldType) fieldType;
        NumberFieldMapper.NumberType numberType = numericFieldType.numberType();
        if (numberType != NumberFieldMapper.NumberType.LONG && numberType != NumberFieldMapper.NumberType.UNSIGNED_LONG) {
            throw new QueryShardException(
                context,
                "field ["
                    + fieldName
                    + "] is of type ["
                    + numberType.typeName()
                    + "], bitmap_terms query requires a long or unsigned_long field"
            );
        }

        Roaring64NavigableMap roaring = new Roaring64NavigableMap();
        try {
            roaring.deserializePortable(new DataInputStream(new ByteArrayInputStream(bitmap)));
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to deserialize the 64-bit bitmap.", e);
        }

        boolean isSearchable = fieldType.isSearchable();
        boolean hasDocValues = fieldType.hasDocValues();

        // unsigned_long uses BigIntegerPoint (128-bit), so the LongPoint-based index query
        // is only applicable for long fields
        boolean canUseIndexQuery = (numberType == NumberFieldMapper.NumberType.LONG) && isSearchable;

        if (canUseIndexQuery && hasDocValues) {
            return new IndexOrDocValuesQuery(
                new Bitmap64IndexQuery(fieldName, roaring),
                new Bitmap64DocValuesQuery(fieldName, roaring)
            );
        }
        if (canUseIndexQuery) {
            return new Bitmap64IndexQuery(fieldName, roaring);
        }
        return new Bitmap64DocValuesQuery(fieldName, roaring);
    }

    @Override
    protected boolean doEquals(Bitmap64TermsQueryBuilder other) {
        return Objects.equals(fieldName, other.fieldName) && Arrays.equals(bitmap, other.bitmap);
    }

    @Override
    protected int doHashCode() {
        return Objects.hash(fieldName, Arrays.hashCode(bitmap));
    }

    @Override
    public String getWriteableName() {
        return NAME;
    }
}
