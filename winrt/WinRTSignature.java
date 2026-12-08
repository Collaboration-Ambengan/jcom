/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Opus 5.5.
 */

package jcom.winrt;

import jcom.winmd.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/**
 * WinRT type signatures and the IIDs of parameterized (generic) interfaces and delegates.
 *
 * A generic instance such as {@code IAsyncOperation<BluetoothAdapter>} has no GuidAttribute
 * in the .winmd: its IID is derived from the type signature string, as Windows itself does
 * (RoGetParameterizedTypeInstanceIID):
 * <pre>
 *   sig = "pinterface({9fc2b0bb-e446-44e2-aa61-9cab8f636af2};rc(Windows.Devices.Bluetooth.BluetoothAdapter;{...}))"
 *   h   = SHA-1( 11f47ad5-7b73-42c0-abae-878b1e16adee (16 bytes, big-endian) || UTF-8(sig) )
 *   iid = h[0..15] read as a big-endian GUID, with version 5 and RFC 4122 variant bits set
 * </pre>
 *
 * Signature grammar per type kind:
 * <pre>
 *   Boolean b1, Char16 c2, Int8 i1, UInt8 u1, Int16 i2, UInt16 u2, Int32 i4, UInt32 u4,
 *   Int64 i8, UInt64 u8, Single f4, Double f8, String string, Guid g16,
 *   Object cinterface(IInspectable)
 *   interface         {guid}
 *   delegate          delegate({guid})
 *   generic instance  pinterface({guid};arg1;arg2...)
 *   runtime class     rc(Full.Name;default-interface-signature)
 *   enum              enum(Full.Name;i4)   or u4 for [Flags] enums
 *   struct            struct(Full.Name;field1;field2...)
 * </pre>
 */
public final class WinRTSignature {

    /** Namespace GUID for WinRT parameterized type IIDs, big-endian bytes. */
    private static final byte[] PINTERFACE_NAMESPACE = {
        (byte) 0x11, (byte) 0xf4, (byte) 0x7a, (byte) 0xd5, (byte) 0x7b, (byte) 0x73, (byte) 0x42, (byte) 0xc0,
        (byte) 0xab, (byte) 0xae, (byte) 0x87, (byte) 0x8b, (byte) 0x1e, (byte) 0x16, (byte) 0xad, (byte) 0xee };

    private static final Map<String, String> FUNDAMENTAL = Map.ofEntries(
        Map.entry( "Boolean", "b1" ),  Map.entry( "Char16", "c2" ),
        Map.entry( "Int8",    "i1" ),  Map.entry( "UInt8",  "u1" ),
        Map.entry( "Int16",   "i2" ),  Map.entry( "UInt16", "u2" ),
        Map.entry( "Int32",   "i4" ),  Map.entry( "UInt32", "u4" ),
        Map.entry( "Int64",   "i8" ),  Map.entry( "UInt64", "u8" ),
        Map.entry( "Single",  "f4" ),  Map.entry( "Double", "f8" ),
        Map.entry( "String",  "string" ), Map.entry( "Guid", "g16" ),
        Map.entry( "Object",  "cinterface(IInspectable)" ) );

    private final WinMDReader winmd;

    public WinRTSignature( final WinMDReader winmd ) { this.winmd = winmd; }

    /**
     * IID of an interface or delegate type: its GuidAttribute for a plain type, the
     * signature-derived IID for a generic instance.
     *
     * @param type e.g. {@code WinMDTypeRef.parse("Windows.Foundation.IAsyncOperation<Boolean>")}
     */
    public UUID iid( final WinMDTypeRef type )
    {
        if( !type.isGenericInstance() ) {
            final WinMDType t = lookup( type.name );
            if( t.guid == null ) throw new IllegalArgumentException( "Not an interface or delegate: " + type );
            return t.guid;
        }
        return iidFromSignature( signature( type ) );
    }

    /** The WinRT type signature string of a type (see the class comment for the grammar). */
    public String signature( final WinMDTypeRef type )
    {
        final String fundamental = FUNDAMENTAL.get( type.name );
        if( fundamental != null && !type.isGenericInstance() ) return fundamental;

        final WinMDType t = lookup( type.name );
        if( type.isGenericInstance() ) {
            if( t.guid == null || t.genericArity() != type.args.size() )
                throw new IllegalArgumentException( "Not a generic interface/delegate of arity "
                    + type.args.size() + ": " + type.name );
            final StringJoiner j = new StringJoiner( ";", "pinterface(" + braced( t.guid ) + ";", ")" );
            for( final WinMDTypeRef a : type.args ) j.add( signature( a ) );
            return j.toString();
        }
        if( t.genericArity() != 0 )
            throw new IllegalArgumentException( "Generic type needs " + t.genericArity() + " argument(s): " + type.name );
        return switch( t.kind ) {
            case INTERFACE -> braced( t.guid );
            case DELEGATE  -> "delegate(" + braced( t.guid ) + ")";
            case ENUM      -> "enum(" + t.fullName + ";" + FUNDAMENTAL.get( t.enumUnderlying ) + ")";
            case STRUCT    -> {
                final StringJoiner j = new StringJoiner( ";", "struct(" + t.fullName + ";", ")" );
                for( final WinMDTypeRef f : t.structFields ) j.add( signature( f ) );
                yield j.toString();
            }
            case CLASS     -> {
                if( t.defaultInterface == null )
                    throw new IllegalArgumentException( "Runtime class has no default interface: " + t.fullName );
                yield "rc(" + t.fullName + ";" + signature( t.defaultInterface ) + ")";
            }
        };
    }

    /** IID for a type signature string: SHA-1 based name GUID in the WinRT pinterface namespace. */
    public static UUID iidFromSignature( final String signature )
    {
        final byte[] h;
        try {
            final MessageDigest sha1 = MessageDigest.getInstance( "SHA-1" );
            sha1.update( PINTERFACE_NAMESPACE );
            sha1.update( signature.getBytes( StandardCharsets.UTF_8 ) );
            h = sha1.digest();
        }
        catch( final NoSuchAlgorithmException e ) { throw new IllegalStateException( e ); }
        h[6] = (byte) ((h[6] & 0x0F) | 0x50); // version 5
        h[8] = (byte) ((h[8] & 0x3F) | 0x80); // RFC 4122 variant
        long msb = 0, lsb = 0;
        for( int i = 0; i < 8; i++ ) msb = (msb << 8) | (h[i]     & 0xFF);
        for( int i = 0; i < 8; i++ ) lsb = (lsb << 8) | (h[8 + i] & 0xFF);
        return new UUID( msb, lsb );
    }

    private WinMDType lookup( final String name )
    {
        final WinMDType t = winmd.getType( name );
        if( t == null ) throw new IllegalArgumentException( "Unknown WinRT type: " + name );
        return t;
    }

    private static String braced( final UUID guid ) { return "{" + guid + "}"; }
}
