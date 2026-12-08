/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.winmd;

import java.util.*;

/**
 * A reference to a WinRT type, possibly a generic instance.
 *
 * Names are fully qualified WinRT names ("Windows.Devices.Bluetooth.BluetoothAdapter"),
 * generic type names carry their arity ("Windows.Foundation.IAsyncOperation`1"), and
 * fundamental types use their short names: Boolean, Char16, Int8, UInt8, Int16, UInt16,
 * Int32, UInt32, Int64, UInt64, Single, Double, String, Object, Guid.
 *
 * Text form (see {@link #parse}):
 * <pre>
 *   Windows.Foundation.IAsyncOperation`1&lt;Windows.Devices.Bluetooth.BluetoothAdapter&gt;
 *   Windows.Foundation.Collections.IMap&lt;String, Int32&gt;      (arity suffix may be omitted)
 * </pre>
 */
public final class WinMDTypeRef {

    /** Fully qualified type name, or a fundamental type's short name. */
    public final String             name;

    /** Generic arguments; empty for a non-generic type. */
    public final List<WinMDTypeRef> args;

    public WinMDTypeRef( final String name, final List<WinMDTypeRef> args )
    {
        this.name = name;
        this.args = List.copyOf( args );
    }

    public WinMDTypeRef( final String name ) { this( name, List.of() ); }

    /** True for a generic instance such as {@code IVector`1<String>}. */
    public boolean isGenericInstance() { return !args.isEmpty(); }

    /**
     * Parse the text form. Whitespace around names is ignored. A generic name without
     * a {@code `N} suffix gets one from its argument count.
     *
     * @throws IllegalArgumentException on unbalanced brackets or empty names
     */
    public static WinMDTypeRef parse( final String text )
    {
        final int[]        pos    = { 0 };
        final WinMDTypeRef result = parseAt( text, pos );
        skipSpaces( text, pos );
        if( pos[0] != text.length() )
            throw new IllegalArgumentException( "Unexpected '" + text.charAt( pos[0] ) + "' at " + pos[0] + " in: " + text );
        return result;
    }

    private static WinMDTypeRef parseAt( final String text, final int[] pos )
    {
        skipSpaces( text, pos );
        final int start = pos[0];
        while( pos[0] < text.length() && "<>,".indexOf( text.charAt( pos[0] ) ) < 0 ) pos[0]++;
        String name = text.substring( start, pos[0] ).trim();
        if( name.isEmpty() ) throw new IllegalArgumentException( "Missing type name at " + start + " in: " + text );

        final List<WinMDTypeRef> args = new ArrayList<>();
        if( pos[0] < text.length() && text.charAt( pos[0] ) == '<' ) {
            do {
                pos[0]++; // skip '<' or ','
                args.add( parseAt( text, pos ) );
                skipSpaces( text, pos );
            } while( pos[0] < text.length() && text.charAt( pos[0] ) == ',' );
            if( pos[0] >= text.length() || text.charAt( pos[0] ) != '>' )
                throw new IllegalArgumentException( "Missing '>' in: " + text );
            pos[0]++;
            if( name.indexOf( '`' ) < 0 ) name = name + "`" + args.size();
        }
        return new WinMDTypeRef( name, args );
    }

    private static void skipSpaces( final String text, final int[] pos )
    {
        while( pos[0] < text.length() && Character.isWhitespace( text.charAt( pos[0] ) ) ) pos[0]++;
    }

    @Override public String toString()
    {
        if( args.isEmpty() ) return name;
        final StringJoiner j = new StringJoiner( ", ", name + "<", ">" );
        for( final WinMDTypeRef a : args ) j.add( a.toString() );
        return j.toString();
    }

    @Override public boolean equals( final Object o )
    {
        return o instanceof WinMDTypeRef t && name.equals( t.name ) && args.equals( t.args );
    }

    @Override public int hashCode() { return name.hashCode() * 31 + args.hashCode(); }
}
