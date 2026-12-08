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
 * What a .winmd file says about one WinRT type, as far as type signatures need it
 * (see {@code jcom.winrt.WinRTSignature}).
 */
public final class WinMDType {

    /** Kind of WinRT type. */
    public enum Kind { INTERFACE, DELEGATE, CLASS, ENUM, STRUCT }

    public final Kind               kind;

    /** Fully qualified name; generic types carry their arity, e.g. "Windows.Foundation.IAsyncOperation`1". */
    public final String             fullName;

    /** GuidAttribute value: interfaces and delegates only, otherwise null. */
    public final UUID               guid;

    /** Default interface: runtime classes only (null for static-only classes). */
    public final WinMDTypeRef       defaultInterface;

    /** Underlying type of an enum: "Int32", or "UInt32" for [Flags] enums. Null otherwise. */
    public final String             enumUnderlying;

    /** Instance field types of a struct, in declaration order. Empty otherwise. */
    public final List<WinMDTypeRef> structFields;

    public WinMDType( final Kind kind, final String fullName, final UUID guid,
        final WinMDTypeRef defaultInterface, final String enumUnderlying,
        final List<WinMDTypeRef> structFields )
    {
        this.kind             = kind;
        this.fullName         = fullName;
        this.guid             = guid;
        this.defaultInterface = defaultInterface;
        this.enumUnderlying   = enumUnderlying;
        this.structFields     = List.copyOf( structFields );
    }

    /** Number of generic parameters, from the "`N" suffix of the name (0 if none). */
    public int genericArity()
    {
        final int tick = fullName.lastIndexOf( '`' );
        return tick < 0 ? 0 : Integer.parseInt( fullName.substring( tick + 1 ) );
    }

    @Override public String toString()
    {
        return kind + " " + fullName
               + (guid             != null ? " {" + guid + "}"              : "")
               + (defaultInterface != null ? " default=" + defaultInterface : "")
               + (enumUnderlying   != null ? " : " + enumUnderlying         : "")
               + (structFields.isEmpty()   ? ""   : " fields=" + structFields);
    }
}
