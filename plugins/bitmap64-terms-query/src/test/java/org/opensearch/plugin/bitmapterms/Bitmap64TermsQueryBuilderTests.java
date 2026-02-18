/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.bitmapterms;

import org.opensearch.common.io.stream.BytesStreamOutput;
import org.opensearch.core.common.io.stream.StreamInput;
import org.opensearch.core.xcontent.XContentBuilder;
import org.opensearch.core.xcontent.XContentParser;
import org.opensearch.common.xcontent.json.JsonXContent;
import org.opensearch.test.OpenSearchTestCase;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;

import org.roaringbitmap.longlong.Roaring64NavigableMap;

public class Bitmap64TermsQueryBuilderTests extends OpenSearchTestCase {

    private byte[] serializeBitmap(Roaring64NavigableMap bitmap) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        bitmap.serializePortable(dos);
        dos.close();
        return baos.toByteArray();
    }

    public void testFromXContent() throws IOException {
        Roaring64NavigableMap bitmap = new Roaring64NavigableMap();
        bitmap.add(1L);
        bitmap.add(100L);
        bitmap.add(Long.MAX_VALUE);
        byte[] bitmapBytes = serializeBitmap(bitmap);
        String base64 = Base64.getEncoder().encodeToString(bitmapBytes);

        XContentBuilder xContentBuilder = JsonXContent.contentBuilder();
        xContentBuilder.startObject();
        xContentBuilder.field("field", "my_long_field");
        xContentBuilder.field("bitmap", base64);
        xContentBuilder.endObject();

        XContentParser parser = createParser(JsonXContent.jsonXContent, xContentBuilder.toString());
        parser.nextToken(); // START_OBJECT

        Bitmap64TermsQueryBuilder queryBuilder = Bitmap64TermsQueryBuilder.fromXContent(parser);
        assertEquals("my_long_field", queryBuilder.fieldName());
        assertArrayEquals(bitmapBytes, queryBuilder.bitmap());
    }

    public void testSerialization() throws IOException {
        Roaring64NavigableMap bitmap = new Roaring64NavigableMap();
        bitmap.add(42L);
        bitmap.add(Long.MAX_VALUE - 1);
        byte[] bitmapBytes = serializeBitmap(bitmap);

        Bitmap64TermsQueryBuilder original = new Bitmap64TermsQueryBuilder("test_field", bitmapBytes);

        BytesStreamOutput out = new BytesStreamOutput();
        original.writeTo(out);

        StreamInput in = out.bytes().streamInput();
        Bitmap64TermsQueryBuilder deserialized = new Bitmap64TermsQueryBuilder(in);

        assertEquals(original.fieldName(), deserialized.fieldName());
        assertArrayEquals(original.bitmap(), deserialized.bitmap());
        assertEquals(original, deserialized);
        assertEquals(original.hashCode(), deserialized.hashCode());
    }

    public void testEqualsAndHashCode() throws IOException {
        Roaring64NavigableMap bitmap1 = new Roaring64NavigableMap();
        bitmap1.add(1L);
        bitmap1.add(2L);
        byte[] bytes1 = serializeBitmap(bitmap1);

        Roaring64NavigableMap bitmap2 = new Roaring64NavigableMap();
        bitmap2.add(1L);
        bitmap2.add(2L);
        byte[] bytes2 = serializeBitmap(bitmap2);

        Bitmap64TermsQueryBuilder qb1 = new Bitmap64TermsQueryBuilder("field", bytes1);
        Bitmap64TermsQueryBuilder qb2 = new Bitmap64TermsQueryBuilder("field", bytes2);

        assertEquals(qb1, qb2);
        assertEquals(qb1.hashCode(), qb2.hashCode());

        Bitmap64TermsQueryBuilder qb3 = new Bitmap64TermsQueryBuilder("other_field", bytes1);
        assertNotEquals(qb1, qb3);
    }

    public void testGetWriteableName() {
        Bitmap64TermsQueryBuilder qb = new Bitmap64TermsQueryBuilder("field", new byte[0]);
        assertEquals("long_bitmap_terms", qb.getWriteableName());
    }

    public void testNullFieldThrows() {
        assertThrows(IllegalArgumentException.class, () -> new Bitmap64TermsQueryBuilder(null, new byte[0]));
    }

    public void testNullBitmapThrows() {
        assertThrows(IllegalArgumentException.class, () -> new Bitmap64TermsQueryBuilder("field", null));
    }

    public void testFromXContentMissingField() throws IOException {
        XContentBuilder xContentBuilder = JsonXContent.contentBuilder();
        xContentBuilder.startObject();
        xContentBuilder.field("bitmap", "AAAA");
        xContentBuilder.endObject();

        XContentParser parser = createParser(JsonXContent.jsonXContent, xContentBuilder.toString());
        parser.nextToken();

        assertThrows(IllegalArgumentException.class, () -> Bitmap64TermsQueryBuilder.fromXContent(parser));
    }

    public void testFromXContentMissingBitmap() throws IOException {
        XContentBuilder xContentBuilder = JsonXContent.contentBuilder();
        xContentBuilder.startObject();
        xContentBuilder.field("field", "my_field");
        xContentBuilder.endObject();

        XContentParser parser = createParser(JsonXContent.jsonXContent, xContentBuilder.toString());
        parser.nextToken();

        assertThrows(IllegalArgumentException.class, () -> Bitmap64TermsQueryBuilder.fromXContent(parser));
    }

    public void testXContentRoundTrip() throws IOException {
        Roaring64NavigableMap bitmap = new Roaring64NavigableMap();
        bitmap.add(10L);
        bitmap.add(20L);
        bitmap.add(Long.MIN_VALUE);
        byte[] bitmapBytes = serializeBitmap(bitmap);

        Bitmap64TermsQueryBuilder original = new Bitmap64TermsQueryBuilder("my_field", bitmapBytes);

        XContentBuilder builder = JsonXContent.contentBuilder();
        builder.startObject();
        original.doXContent(builder, null);
        builder.endObject();

        XContentParser parser = createParser(JsonXContent.jsonXContent, builder.toString());
        parser.nextToken(); // START_OBJECT
        parser.nextToken(); // FIELD_NAME "long_bitmap_terms"
        parser.nextToken(); // START_OBJECT

        Bitmap64TermsQueryBuilder parsed = Bitmap64TermsQueryBuilder.fromXContent(parser);
        assertEquals(original.fieldName(), parsed.fieldName());
        assertArrayEquals(original.bitmap(), parsed.bitmap());
    }
}
