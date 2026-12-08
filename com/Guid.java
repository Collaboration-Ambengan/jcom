/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.com;

import java.lang.foreign.*;
import java.util.UUID;

/**
 * Conversions between Java UUIDs and the 16-byte Windows GUID layout:
 * Data1 (uint32), Data2 and Data3 (uint16) little-endian, Data4 (8 bytes) as is.
 */
public final class Guid {

    private Guid() {}

    /** The 16 bytes of a Windows GUID. */
    public static byte[] toBytes( final UUID u )
    {
        final byte[] b   = new byte[16];
        final long   msb = u.getMostSignificantBits(), lsb = u.getLeastSignificantBits();
        final int    d1  = (int) (msb >>> 32);
        final int    d2  = (int) (msb >>> 16) & 0xFFFF, d3 = (int) msb & 0xFFFF;
        b[0] = (byte) d1; b[1] = (byte) (d1 >>> 8); b[2] = (byte) (d1 >>> 16); b[3] = (byte) (d1 >>> 24);
        b[4] = (byte) d2; b[5] = (byte) (d2 >>> 8);
        b[6] = (byte) d3; b[7] = (byte) (d3 >>> 8);
        for( int i = 0; i < 8; i++ ) b[8 + i] = (byte) (lsb >>> (56 - 8 * i));
        return b;
    }

    /** A native Windows GUID allocated in {@code arena}. */
    public static MemorySegment toSegment( final UUID u, final Arena arena )
    {
        final MemorySegment seg = arena.allocate( 16 );
        MemorySegment.copy( toBytes( u ), 0, seg, ValueLayout.JAVA_BYTE, 0, 16 );
        return seg;
    }

    /** Read a Windows GUID at offset 0 of {@code seg} (zero-length native segments are widened). */
    public static UUID fromSegment( final MemorySegment seg )
    {
        final MemorySegment g   = seg.byteSize() >= 16 ? seg : seg.reinterpret( 16 );
        final long          msb = ((long) g.get( ValueLayout.JAVA_INT_UNALIGNED, 0 ) << 32)
                                  | ((g.get( ValueLayout.JAVA_SHORT_UNALIGNED, 4 ) & 0xFFFFL) << 16)
                                  | (g.get( ValueLayout.JAVA_SHORT_UNALIGNED, 6 ) & 0xFFFFL);
        long lsb = 0;
        for( int i = 0; i < 8; i++ ) lsb = (lsb << 8) | (g.get( ValueLayout.JAVA_BYTE, 8 + i ) & 0xFFL);
        return new UUID( msb, lsb );
    }
}
