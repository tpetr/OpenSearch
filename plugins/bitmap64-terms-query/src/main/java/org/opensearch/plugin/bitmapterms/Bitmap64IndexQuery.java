/*
 * SPDX-License-Identifier: Apache-2.0
 *
 * The OpenSearch Contributors require contributions made to
 * this file be licensed under the Apache-2.0 license or a
 * compatible open source license.
 */

package org.opensearch.plugin.bitmapterms;

import org.apache.lucene.document.LongPoint;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.PointValues;
import org.apache.lucene.search.ConstantScoreScorer;
import org.apache.lucene.search.ConstantScoreWeight;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.ScoreMode;
import org.apache.lucene.search.Scorer;
import org.apache.lucene.search.ScorerSupplier;
import org.apache.lucene.search.Weight;
import org.apache.lucene.util.Accountable;
import org.apache.lucene.util.ArrayUtil;
import org.apache.lucene.util.DocIdSetBuilder;
import org.apache.lucene.util.RamUsageEstimator;

import java.io.IOException;
import java.util.Objects;

import org.roaringbitmap.longlong.Roaring64NavigableMap;

/**
 * A query that matches all documents containing long values present in a 64-bit bitmap.
 * Uses LongPoint/BKD tree for efficient point value intersection with cell-level pruning.
 */
public class Bitmap64IndexQuery extends Query implements Accountable {

    private final Roaring64NavigableMap bitmap;
    private final String field;
    private final long bitmapMin;
    private final long bitmapMax;

    public Bitmap64IndexQuery(String field, Roaring64NavigableMap bitmap) {
        if (field == null) {
            throw new IllegalArgumentException("field must not be null");
        }
        if (bitmap == null) {
            throw new IllegalArgumentException("bitmap must not be null");
        }
        this.bitmap = bitmap;
        this.field = field;
        if (!bitmap.isEmpty()) {
            this.bitmapMin = bitmap.first();
            this.bitmapMax = bitmap.last();
        } else {
            this.bitmapMin = 0;
            this.bitmapMax = 0;
        }
    }

    @Override
    public Weight createWeight(IndexSearcher searcher, ScoreMode scoreMode, float boost) throws IOException {
        return new ConstantScoreWeight(this, boost) {
            final long cardinality = bitmap.getLongCardinality();

            @Override
            public ScorerSupplier scorerSupplier(LeafReaderContext context) throws IOException {
                LeafReader reader = context.reader();
                PointValues values = reader.getPointValues(field);
                if (values == null) {
                    return null;
                }
                if (values.getNumIndexDimensions() != 1) {
                    throw new IllegalArgumentException("field must have only one dimension");
                }

                return new ScorerSupplier() {
                    long cost = -1;

                    final DocIdSetBuilder result = new DocIdSetBuilder(reader.maxDoc(), values);
                    final ContainsPointVisitor visitor = new ContainsPointVisitor(result);

                    @Override
                    public Scorer get(long leadCost) throws IOException {
                        values.intersect(visitor);
                        return new ConstantScoreScorer(score(), scoreMode, result.build().iterator());
                    }

                    @Override
                    public long cost() {
                        if (cost == -1) {
                            cost = cardinality * 20;
                        }
                        return cost;
                    }
                };
            }

            @Override
            public boolean isCacheable(LeafReaderContext ctx) {
                return true;
            }
        };
    }

    private class ContainsPointVisitor implements PointValues.IntersectVisitor {
        private final DocIdSetBuilder result;
        private final ArrayUtil.ByteArrayComparator comparator;
        private final byte[] encodedMin;
        private final byte[] encodedMax;
        private DocIdSetBuilder.BulkAdder adder;

        public ContainsPointVisitor(DocIdSetBuilder result) {
            this.result = result;
            this.comparator = ArrayUtil.getUnsignedComparator(Long.BYTES);
            this.encodedMin = new byte[Long.BYTES];
            this.encodedMax = new byte[Long.BYTES];
            LongPoint.encodeDimension(bitmapMin, encodedMin, 0);
            LongPoint.encodeDimension(bitmapMax, encodedMax, 0);
        }

        @Override
        public void grow(int count) {
            adder = result.grow(count);
        }

        @Override
        public void visit(int docID) {
            adder.add(docID);
        }

        @Override
        public void visit(DocIdSetIterator iterator) throws IOException {
            adder.add(iterator);
        }

        @Override
        public void visit(int docID, byte[] packedValue) {
            long value = LongPoint.decodeDimension(packedValue, 0);
            if (bitmap.contains(value)) {
                adder.add(docID);
            }
        }

        @Override
        public void visit(DocIdSetIterator iterator, byte[] packedValue) throws IOException {
            long value = LongPoint.decodeDimension(packedValue, 0);
            if (bitmap.contains(value)) {
                adder.add(iterator);
            }
        }

        @Override
        public PointValues.Relation compare(byte[] minPackedValue, byte[] maxPackedValue) {
            // If the cell's max is below our bitmap min, or cell's min is above our bitmap max, prune
            if (comparator.compare(maxPackedValue, 0, encodedMin, 0) < 0) {
                return PointValues.Relation.CELL_OUTSIDE_QUERY;
            }
            if (comparator.compare(minPackedValue, 0, encodedMax, 0) > 0) {
                return PointValues.Relation.CELL_OUTSIDE_QUERY;
            }
            // If the cell is a single value and the bitmap contains it, the whole cell matches
            if (comparator.compare(minPackedValue, 0, maxPackedValue, 0) == 0) {
                long value = LongPoint.decodeDimension(minPackedValue, 0);
                if (bitmap.contains(value)) {
                    return PointValues.Relation.CELL_INSIDE_QUERY;
                } else {
                    return PointValues.Relation.CELL_OUTSIDE_QUERY;
                }
            }
            return PointValues.Relation.CELL_CROSSES_QUERY;
        }
    }

    @Override
    public Query rewrite(IndexSearcher indexSearcher) throws IOException {
        if (bitmap.isEmpty()) {
            return new MatchNoDocsQuery();
        }
        return super.rewrite(indexSearcher);
    }

    @Override
    public String toString(String field) {
        return "Bitmap64IndexQuery(field=" + this.field + ")";
    }

    @Override
    public void visit(QueryVisitor visitor) {
        if (visitor.acceptField(field)) {
            visitor.visitLeaf(this);
        }
    }

    @Override
    public boolean equals(Object other) {
        if (sameClassAs(other) == false) {
            return false;
        }
        Bitmap64IndexQuery that = (Bitmap64IndexQuery) other;
        return field.equals(that.field) && bitmap.equals(that.bitmap);
    }

    @Override
    public int hashCode() {
        return Objects.hash(classHash(), field, bitmap);
    }

    @Override
    public long ramBytesUsed() {
        return RamUsageEstimator.shallowSizeOfInstance(Bitmap64IndexQuery.class) + RamUsageEstimator.sizeOf(field) + bitmap
            .getLongSizeInBytes();
    }
}
