/*
 * Copyright (C) 2026 Collaboration-Ambengan
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/Collaboration-Ambengan
 *
 * Created with a lot of assistance from Claude Sonnet 4.6.
 */

package jcom.winmd;

import jcom.ecma335.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.*;

/**
 * High-level reader that extracts WinRT interface metadata from a .winmd file.
 *
 * Builds on CliMetadataReader + MetadataTables + HeapReader to produce
 * WinMDInterface objects — one per WinRT interface in the file.
 *
 * Usage:
 * <pre>
 *   WinMDReader reader = new WinMDReader();
 *   reader.load(WinMDLocator.find());
 *
 *   WinMDInterface iface = reader.getInterface(
 *       "Windows.Devices.Bluetooth.GenericAttributeProfile.IGattCharacteristic");
 *   int slot = iface.slotOf("WriteValueAsync");  // e.g. 16
 *   UUID iid  = iface.guid;
 * </pre>
 */
public class WinMDReader {
    /** All WinRT interfaces keyed by full name. Populated by buildInterfaces(). */
    private final Map<String, WinMDInterface>          interfacesByName = new LinkedHashMap<>();

    /** All WinRT interfaces, delegates, classes, enums and structs keyed by full name. */
    private final Map<String, WinMDType>               typesByName      = new HashMap<>();

    // ── Public API ───────────────────────────────────────────────────────────

    /**
     * Load and parse a .winmd file. May be called several times: the types of all loaded
     * files are combined (e.g. the per-namespace files of System32\WinMetadata, see
     * {@link WinMDLocator#findAll()}). References between files resolve by type name.
     */
    public void load( final Path winmdPath ) throws IOException
    {
        new Module( winmdPath ).load();
    }

    /** Load several .winmd files (see {@link #load(Path)}). */
    public void loadAll( final Collection<Path> winmdPaths ) throws IOException
    {
        for( final Path p : winmdPaths ) load( p );
    }

    /**
     * Get any WinRT type (interface, delegate, class, enum or struct) by full name.
     * Generic types need their arity suffix: "Windows.Foundation.IAsyncOperation`1".
     *
     * @return the type, or null if this .winmd does not define it
     */
    public WinMDType getType( final String fullName ) { return typesByName.get( fullName ); }

    /**
     * Get an interface by fully qualified name.
     *
     * @param fullName e.g. "Windows.Devices.Bluetooth.GenericAttributeProfile.IGattCharacteristic"
     * @throws IllegalArgumentException if not found
     */
    public WinMDInterface getInterface( final String fullName )
    {
        final WinMDInterface iface = interfacesByName.get( fullName );
        if( iface == null )
            throw new IllegalArgumentException(
                "Interface not found: " + fullName
                + "\nKnown interfaces in same namespace: "
                + interfacesByName.keySet().stream()
                    .filter( k -> k.startsWith( fullName.substring( 0, fullName.lastIndexOf( '.' ) + 1 ) ) )
                    .toList() );
        return iface;
    }

    /**
     * Find an interface by simple name (case-sensitive).
     * Returns the first match; use findAllVersions() to get all versioned variants.
     */
    public WinMDInterface findInterface( final String simpleName )
    {
        for( final WinMDInterface i : interfacesByName.values() )
            if( simpleName.equals( i.simpleName ) ) return i;
        return null;
    }

    /**
     * Find all versioned interfaces for a base name, e.g. "IGattCharacteristic" returns
     * [IGattCharacteristic, IGattCharacteristic2, IGattCharacteristic3] in version order.
     */
    public List<WinMDInterface> findAllVersions( final String baseName )
    {
        return interfacesByName.values().stream()
            .filter( i -> {
                final String s      = i.simpleName;
                if( !s.startsWith( baseName ) ) return false;
                final String suffix = s.substring( baseName.length() );
                return suffix.isEmpty() || suffix.matches( "\\d+" );
            } )
            .sorted( Comparator.comparingInt( (WinMDInterface i) -> i.simpleName.length() )
                .thenComparing( i -> i.simpleName ) )
            .toList();
    }

    /** Return all known interface names. */
    public Set<String> allInterfaceNames()
    {
        return Collections.unmodifiableSet( interfacesByName.keySet() );
    }

    /** Return all interfaces in the given namespace. */
    public List<WinMDInterface> interfacesInNamespace( final String namespace )
    {
        return interfacesByName.values().stream()
            .filter( i -> namespace.equals( i.namespace ) )
            .toList();
    }

    // ── One .winmd file ──────────────────────────────────────────────────────

    /** Tables of one .winmd file; row indices are per file. Results go into the reader's maps. */
    private final class Module {

        // ── Parsed tables (populated by load()) ─────────────────────────────────
        private final CliMetadataReader meta;
        private final MetadataTables    tables;
        private final HeapReader        heaps;


        /** TypeDef rows keyed by 1-based row index (WinRT interfaces only). */
        private final Map<Integer, TableRows.TypeDefRow>   typeDefs         = new HashMap<>();

        /** MethodDef rows keyed by 1-based row index. */
        private final Map<Integer, TableRows.MethodDefRow> methodDefs       = new HashMap<>();

        /** TypeRef rows keyed by 1-based row index. */
        private final Map<Integer, TableRows.TypeRefRow>   typeRefs         = new HashMap<>();

        /** MemberRef rows keyed by 1-based row index. */
        private final Map<Integer, TableRows.MemberRefRow> memberRefs       = new HashMap<>();

        /** GUIDs keyed by TypeDef row index. Populated by loadCustomAttributes(). */
        private final Map<Integer, UUID>                   typeDefGuids     = new HashMap<>();

        /**
         * methodListIndex for every TypeDef row (including non-WinRT ones), sorted by row index.
         * Needed to compute method ranges in buildInterfaces().
         */
        private final TreeMap<Integer, Integer>            allMethodLists   = new TreeMap<>();

        // ── Type index (populated by buildTypes()) ──────────────────────────────

        /** Every TypeDef row keyed by 1-based row index. */
        private final Map<Integer, TableRows.TypeDefRow>   allTypeDefs      = new HashMap<>();

        /** fieldListIndex for every TypeDef row, sorted by row index. */
        private final TreeMap<Integer, Integer>            allFieldLists    = new TreeMap<>();

        /** Field rows (1-based): [flags, name #Strings index, signature #Blob index]. */
        private final List<int[]>                          fieldRows        = new ArrayList<>();

        /** InterfaceImpl rows (1-based): [class TypeDef row, interface TypeDefOrRef coded index]. */
        private final List<int[]>                          interfaceImpls   = new ArrayList<>();

        /** TypeSpec signature #Blob indices (1-based rows). */
        private final List<Integer>                        typeSpecBlobs    = new ArrayList<>();

        /** InterfaceImpl rows carrying Windows.Foundation.Metadata.DefaultAttribute. */
        private final Set<Integer>                         defaultImplRows  = new HashSet<>();

        Module( final Path winmdPath ) throws IOException
        {
            meta   = new CliMetadataReader(); meta.load( winmdPath );
            tables = new MetadataTables( meta ); tables.parseHeader();
            heaps  = new HeapReader( meta );
        }

        void load()
        {
            loadTypeRefs();
            loadMemberRefs();
            loadTypeDefs();
            loadMethodDefs();
            loadFields();
            loadInterfaceImpls();
            loadTypeSpecs();
            loadCustomAttributes();
            buildInterfaces();
            buildTypes();
        }

        // ── Private table loaders ────────────────────────────────────────────────

        private void loadTypeRefs()
        {
            final ByteBuffer buf        = meta.buffer();
            final int        count      = tables.rowCounts[MetadataTables.TBL_TYPE_REF];
            buf.position( tables.tableOffset( MetadataTables.TBL_TYPE_REF ) );
            final int scopeWidth = tables.codedIndexSize( MetadataTables.CI_RESOLUTION_SCOPE );
            final int strWidth   = tables.stringsIndexSize();
            for( int i = 1; i <= count; i++ ) {
                final int scope   = heaps.readIndex( scopeWidth );
                final int nameIdx = heaps.readIndex( strWidth );
                final int nsIdx   = heaps.readIndex( strWidth );
                final int nextRow = buf.position();
                typeRefs.put( i, new TableRows.TypeRefRow( i, scope,
                    heaps.readString( nameIdx ), heaps.readString( nsIdx ) ) );
                buf.position( nextRow );
            }
        }

        private void loadMemberRefs()
        {
            final ByteBuffer buf        = meta.buffer();
            final int        count      = tables.rowCounts[MetadataTables.TBL_MEMBER_REF];
            buf.position( tables.tableOffset( MetadataTables.TBL_MEMBER_REF ) );
            final int classWidth = tables.codedIndexSize( MetadataTables.CI_MEMBER_REF_PARENT );
            final int strWidth   = tables.stringsIndexSize();
            final int blobWidth  = tables.blobIndexSize();
            for( int i = 1; i <= count; i++ ) {
                final int cls     = heaps.readIndex( classWidth );
                final int nameIdx = heaps.readIndex( strWidth );
                final int sig     = heaps.readIndex( blobWidth );
                final int nextRow = buf.position();
                memberRefs.put( i, new TableRows.MemberRefRow( i, cls,
                    heaps.readString( nameIdx ), sig ) );
                buf.position( nextRow );
            }
        }

        private void loadTypeDefs()
        {
            final ByteBuffer buf          = meta.buffer();
            final int        count        = tables.rowCounts[MetadataTables.TBL_TYPE_DEF];
            buf.position( tables.tableOffset( MetadataTables.TBL_TYPE_DEF ) );
            final int strWidth     = tables.stringsIndexSize();
            final int extendsWidth = tables.codedIndexSize( MetadataTables.CI_TYPE_DEF_OR_REF );
            final int fieldWidth   = tables.tableIndexSize( MetadataTables.TBL_FIELD );
            final int methodWidth  = tables.tableIndexSize( MetadataTables.TBL_METHOD_DEF );
            for( int i = 1; i <= count; i++ ) {
                final int                  flags   = buf.getInt();
                final int                  nameIdx = heaps.readIndex( strWidth );
                final int                  nsIdx   = heaps.readIndex( strWidth );
                final int                  ext     = heaps.readIndex( extendsWidth );
                final int                  field   = heaps.readRowIndex( fieldWidth );
                final int                  meth    = heaps.readRowIndex( methodWidth );
                final int                  nextRow = buf.position();
                final TableRows.TypeDefRow row     = new TableRows.TypeDefRow( i, flags,
                    heaps.readString( nameIdx ), heaps.readString( nsIdx ), ext, field, meth );
                buf.position( nextRow );
                allMethodLists.put( i, meth );
                allFieldLists.put( i, field );
                allTypeDefs.put( i, row );
                if( row.isInterface() && row.isWindowsRuntime() ) typeDefs.put( i, row );
            }
        }

        private void loadMethodDefs()
        {
            final ByteBuffer buf        = meta.buffer();
            final int        count      = tables.rowCounts[MetadataTables.TBL_METHOD_DEF];
            buf.position( tables.tableOffset( MetadataTables.TBL_METHOD_DEF ) );
            final int strWidth   = tables.stringsIndexSize();
            final int blobWidth  = tables.blobIndexSize();
            final int paramWidth = tables.tableIndexSize( MetadataTables.TBL_PARAM );
            for( int i = 1; i <= count; i++ ) {
                final int rva       = buf.getInt();
                final int implFlags = buf.getShort() & 0xFFFF;
                final int flags     = buf.getShort() & 0xFFFF;
                final int nameIdx   = heaps.readIndex( strWidth );
                final int sig       = heaps.readIndex( blobWidth );
                final int param     = heaps.readRowIndex( paramWidth );
                final int nextRow   = buf.position();
                methodDefs.put( i, new TableRows.MethodDefRow( i, rva, implFlags, flags,
                    heaps.readString( nameIdx ), sig, param ) );
                buf.position( nextRow );
            }
        }

        /**
         * Walk the CustomAttribute table and populate typeDefGuids for every TypeDef that has
         * a GuidAttribute (Windows.Foundation.Metadata.GuidAttribute) applied to it.
         *
         * MemberRefParent coded index tag 1 = TypeRef.
         * HasCustomAttribute coded index tag 3 = TypeDef.
         * CustomAttributeType coded index tag 3 = MemberRef.
         */
        private void loadCustomAttributes()
        {
            // Pre-build set of MemberRef row indices that are GuidAttribute constructors
            final Set<Integer> guidCtorMemberRefs    = new HashSet<>();
            final Set<Integer> defaultCtorMemberRefs = new HashSet<>();
            for( final TableRows.MemberRefRow mr : memberRefs.values() ) {
                if( !".ctor".equals( mr.name ) ) continue;
                final int tag      = mr.classCodedIndex & 0x7; // MemberRefParent: 3 tag bits
                final int rowIndex = mr.classCodedIndex >>> 3;
                if( tag == 1 ) {                               // TypeRef
                    final TableRows.TypeRefRow tr = typeRefs.get( rowIndex );
                    if( tr != null
                        && "GuidAttribute".equals( tr.typeName )
                        && "Windows.Foundation.Metadata".equals( tr.typeNamespace ) )
                        guidCtorMemberRefs.add( mr.rowIndex );
                    if( tr != null
                        && "DefaultAttribute".equals( tr.typeName )
                        && "Windows.Foundation.Metadata".equals( tr.typeNamespace ) )
                        defaultCtorMemberRefs.add( mr.rowIndex );
                }
            }

            final ByteBuffer buf         = meta.buffer();
            final int        count       = tables.rowCounts[MetadataTables.TBL_CUSTOM_ATTRIBUTE];
            buf.position( tables.tableOffset( MetadataTables.TBL_CUSTOM_ATTRIBUTE ) );
            final int parentWidth = tables.codedIndexSize( MetadataTables.CI_HAS_CUSTOM_ATTRIBUTE );
            final int typeWidth   = tables.codedIndexSize( MetadataTables.CI_CUSTOM_ATTRIBUTE_TYPE );
            final int blobWidth   = tables.blobIndexSize();
            for( int i = 1; i <= count; i++ ) {
                final int parentCoded = heaps.readIndex( parentWidth );
                final int typeCoded   = heaps.readIndex( typeWidth );
                final int valueBlob   = heaps.readIndex( blobWidth );
                final int nextRow     = buf.position(); // save before any heap access

                final int typeTag = typeCoded & 0x7;   // CustomAttributeType: 3 tag bits, MemberRef=3
                final int typeRow = typeCoded >>> 3;
                if( typeTag == 3 && defaultCtorMemberRefs.contains( typeRow )
                    && (parentCoded & 0x1F) == 5 )      // HasCustomAttribute: InterfaceImpl=5
                    defaultImplRows.add( parentCoded >>> 5 );
                if( typeTag == 3 && guidCtorMemberRefs.contains( typeRow ) ) {
                    final int parentTag = parentCoded & 0x1F; // HasCustomAttribute: 5 tag bits, TypeDef=3
                    final int parentRow = parentCoded >>> 5;
                    if( parentTag == 3 ) {
                        try {
                            typeDefGuids.put( parentRow, heaps.readGuidFromBlob( heaps.readBlob( valueBlob ) ) );
                        }
                        catch( final Exception ignored ) {}
                    }
                }
                buf.position( nextRow ); // restore for next row
            }
        }

        private void loadFields()
        {
            final ByteBuffer buf       = meta.buffer();
            final int        count     = tables.rowCounts[MetadataTables.TBL_FIELD];
            buf.position( tables.tableOffset( MetadataTables.TBL_FIELD ) );
            final int strWidth  = tables.stringsIndexSize();
            final int blobWidth = tables.blobIndexSize();
            fieldRows.add( null ); // rows are 1-based
            for( int i = 1; i <= count; i++ ) {
                final int flags = buf.getShort() & 0xFFFF;
                final int name  = heaps.readIndex( strWidth );
                final int sig   = heaps.readIndex( blobWidth );
                fieldRows.add( new int[]{ flags, name, sig } );
            }
        }

        private void loadInterfaceImpls()
        {
            final ByteBuffer buf        = meta.buffer();
            final int        count      = tables.rowCounts[MetadataTables.TBL_INTERFACE_IMPL];
            buf.position( tables.tableOffset( MetadataTables.TBL_INTERFACE_IMPL ) );
            final int classWidth = tables.tableIndexSize( MetadataTables.TBL_TYPE_DEF );
            final int ifaceWidth = tables.codedIndexSize( MetadataTables.CI_TYPE_DEF_OR_REF );
            interfaceImpls.add( null );
            for( int i = 1; i <= count; i++ ) {
                final int cls   = heaps.readRowIndex( classWidth );
                final int iface = heaps.readIndex( ifaceWidth );
                interfaceImpls.add( new int[]{ cls, iface } );
            }
        }

        private void loadTypeSpecs()
        {
            final ByteBuffer buf       = meta.buffer();
            final int        count     = tables.rowCounts[MetadataTables.TBL_TYPE_SPEC];
            buf.position( tables.tableOffset( MetadataTables.TBL_TYPE_SPEC ) );
            final int blobWidth = tables.blobIndexSize();
            typeSpecBlobs.add( null );
            for( int i = 1; i <= count; i++ ) typeSpecBlobs.add( heaps.readIndex( blobWidth ) );
        }

        /**
         * Classify every WinRT TypeDef and record what type signatures need: GUIDs of interfaces
         * and delegates, the default interface of classes, the underlying type of enums and the
         * field types of structs. Types whose metadata cannot be decoded are left out.
         */
        private void buildTypes()
        {
            final Map<Integer, WinMDTypeRef> defaults = new HashMap<>();
            for( int i = 1; i < interfaceImpls.size(); i++ ) {
                if( !defaultImplRows.contains( i ) ) continue;
                try { defaults.put( interfaceImpls.get( i )[0], typeDefOrRef( interfaceImpls.get( i )[1] ) ); }
                catch( final RuntimeException ignored ) {}
            }

            final int totalFields = tables.rowCounts[MetadataTables.TBL_FIELD];
            for( final TableRows.TypeDefRow td : allTypeDefs.values() ) {
                if( !td.isWindowsRuntime() ) continue;
                try {
                    final String base = td.isInterface() ? null : typeDefOrRefName( td.extendsCodedIndex );
                    final WinMDType.Kind kind;
                    if( td.isInterface() )                        kind = WinMDType.Kind.INTERFACE;
                    else if( "System.MulticastDelegate".equals( base ) ) kind = WinMDType.Kind.DELEGATE;
                    else if( "System.Enum".equals( base ) )       kind = WinMDType.Kind.ENUM;
                    else if( "System.ValueType".equals( base ) )  kind = WinMDType.Kind.STRUCT;
                    else if( "System.Attribute".equals( base ) )  continue;
                    else                                          kind = WinMDType.Kind.CLASS;

                    String                   underlying = null;
                    final List<WinMDTypeRef> fields     = new ArrayList<>();
                    if( kind == WinMDType.Kind.ENUM || kind == WinMDType.Kind.STRUCT ) {
                        final Map.Entry<Integer, Integer> next = allFieldLists.higherEntry( td.rowIndex );
                        final int end = (next != null) ? next.getValue() - 1 : totalFields;
                        for( int f = td.fieldListIndex; f <= end; f++ ) {
                            final int[] fr = fieldRows.get( f );
                            if( (fr[0] & 0x0010) != 0 ) continue; // static: enum constants
                            final WinMDTypeRef ft = decodeFieldSig( heaps.readBlob( fr[2] ) );
                            if( kind == WinMDType.Kind.ENUM ) underlying = ft.name; // the value__ field
                            else fields.add( ft );
                        }
                    }
                    final boolean hasGuid = kind == WinMDType.Kind.INTERFACE || kind == WinMDType.Kind.DELEGATE;
                    typesByName.put( td.fullName(), new WinMDType( kind, td.fullName(),
                        hasGuid ? typeDefGuids.get( td.rowIndex ) : null,
                        kind == WinMDType.Kind.CLASS ? defaults.get( td.rowIndex ) : null,
                        underlying, fields ) );
                }
                catch( final RuntimeException ignored ) {}
            }
        }

        // ── Signature blob decoding ──────────────────────────────────────────────

        /** Fundamental types by ECMA-335 ELEMENT_TYPE code (§II.23.1.16). */
        private static final Map<Integer, String> ELEMENT_TYPES = Map.ofEntries(
            Map.entry( 0x02, "Boolean" ), Map.entry( 0x03, "Char16" ),
            Map.entry( 0x04, "Int8" ),    Map.entry( 0x05, "UInt8" ),
            Map.entry( 0x06, "Int16" ),   Map.entry( 0x07, "UInt16" ),
            Map.entry( 0x08, "Int32" ),   Map.entry( 0x09, "UInt32" ),
            Map.entry( 0x0A, "Int64" ),   Map.entry( 0x0B, "UInt64" ),
            Map.entry( 0x0C, "Single" ),  Map.entry( 0x0D, "Double" ),
            Map.entry( 0x0E, "String" ),  Map.entry( 0x1C, "Object" ) );

        /** Decode a FieldSig blob (§II.23.2.4): FIELD (0x06), optional custom modifiers, Type. */
        private WinMDTypeRef decodeFieldSig( final byte[] blob )
        {
            if( blob.length == 0 || blob[0] != 0x06 ) throw new IllegalArgumentException( "Not a FieldSig" );
            final int[] pos = { 1 };
            while( (blob[pos[0]] & 0xFF) == 0x1F || (blob[pos[0]] & 0xFF) == 0x20 ) { // CMOD_REQD / CMOD_OPT
                pos[0]++;
                compressed( blob, pos );
            }
            return decodeType( blob, pos );
        }

        /** Decode one Type (§II.23.2.12) at pos, advancing pos. Arrays and generic parameters are not supported. */
        private WinMDTypeRef decodeType( final byte[] blob, final int[] pos )
        {
            final int    et   = blob[pos[0]++] & 0xFF;
            final String prim = ELEMENT_TYPES.get( et );
            if( prim != null ) return new WinMDTypeRef( prim );
            switch( et ) {
                case 0x11: case 0x12:                 // VALUETYPE / CLASS TypeDefOrRefEncoded
                    return typeDefOrRef( compressed( blob, pos ) );
                case 0x15: {                          // GENERICINST (CLASS|VALUETYPE) type argCount args
                    pos[0]++;
                    final String             name  = typeDefOrRefName( compressed( blob, pos ) );
                    final int                count = compressed( blob, pos );
                    final List<WinMDTypeRef> args  = new ArrayList<>();
                    for( int i = 0; i < count; i++ ) args.add( decodeType( blob, pos ) );
                    return new WinMDTypeRef( name, args );
                }
                default:
                    throw new IllegalArgumentException( "Unsupported element type 0x" + Integer.toHexString( et ) );
            }
        }

        /** Resolve a TypeDefOrRef coded index; a TypeSpec is decoded from its blob. */
        private WinMDTypeRef typeDefOrRef( final int coded )
        {
            if( (coded & 0x3) == 2 ) {
                final byte[] blob = heaps.readBlob( typeSpecBlobs.get( coded >>> 2 ) );
                return decodeType( blob, new int[]{ 0 } );
            }
            return new WinMDTypeRef( typeDefOrRefName( coded ) );
        }

        /** Full name of a TypeDef or TypeRef given as a TypeDefOrRef coded index; System.Guid becomes "Guid". */
        private String typeDefOrRefName( final int coded )
        {
            final int    row  = coded >>> 2;
            final String name = switch( coded & 0x3 ) {
                case 0  -> allTypeDefs.get( row ).fullName();
                case 1  -> typeRefs.get( row ).fullName();
                default -> throw new IllegalArgumentException( "TypeSpec where a named type was expected" );
            };
            return "System.Guid".equals( name ) ? "Guid" : name;
        }

        /** Read an ECMA-335 compressed unsigned integer from a blob at pos, advancing pos. */
        private static int compressed( final byte[] blob, final int[] pos )
        {
            final int b0 = blob[pos[0]++] & 0xFF;
            if( (b0 & 0x80) == 0    ) return b0;
            if( (b0 & 0xC0) == 0x80 ) return ((b0 & 0x3F) << 8) | (blob[pos[0]++] & 0xFF);
            final int v = ((b0 & 0x1F) << 24) | ((blob[pos[0]] & 0xFF) << 16)
                          | ((blob[pos[0] + 1] & 0xFF) << 8) | (blob[pos[0] + 2] & 0xFF);
            pos[0] += 3;
            return v;
        }

        /**
         * Build WinMDInterface objects from the loaded table data.
         *
         * Method range for TypeDef at row R: [methodListIndex(R) .. methodListIndex(R+1) - 1].
         * The last TypeDef's range ends at rowCounts[TBL_METHOD_DEF].
         * Row order within the range = vtable declaration order (ECMA-335).
         */
        private void buildInterfaces()
        {
            final int totalMethods = tables.rowCounts[MetadataTables.TBL_METHOD_DEF];

            for( final TableRows.TypeDefRow td : typeDefs.values() ) {
                final int methodStart = td.methodListIndex;
                final Map.Entry<Integer, Integer> next = allMethodLists.higherEntry( td.rowIndex );
                final int methodEnd = (next != null) ? next.getValue() - 1 : totalMethods;

                final List<String> methods = new ArrayList<>();
                for( int m = methodStart; m <= methodEnd; m++ ) {
                    final TableRows.MethodDefRow md = methodDefs.get( m );
                    if( md != null ) methods.add( md.name );
                }

                interfacesByName.put( td.fullName(),
                    new WinMDInterface( td.typeNamespace, td.typeName,
                        typeDefGuids.get( td.rowIndex ), methods ) );
            }
        }
    }
}
