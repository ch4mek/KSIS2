import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;

/**
 * Utility class for parsing received IP and ICMP packets.
 * Handles parsing of ICMP responses including Time Exceeded and Destination Unreachable.
 */
public class PacketParser {
    
    // IP Header field offsets
    public static final int IP_VERSION_IHL = 0;
    public static final int IP_TOTAL_LENGTH = 2;
    public static final int IP_TTL = 8;
    public static final int IP_PROTOCOL = 9;
    public static final int IP_SRC_ADDR = 12;
    public static final int IP_DST_ADDR = 16;
    public static final int IP_HEADER_MIN_LEN = 20;
    
    // ICMP field offsets (after IP header)
    public static final int ICMP_TYPE = 0;
    public static final int ICMP_CODE = 1;
    public static final int ICMP_CHECKSUM = 2;
    public static final int ICMP_HEADER_LEN = 8;
    
    // ICMP Types
    public static final int ICMP_ECHO_REPLY = 0;
    public static final int ICMP_DEST_UNREACHABLE = 3;
    public static final int ICMP_TIME_EXCEEDED = 11;
    
    // ICMP Codes for Destination Unreachable
    public static final int ICMP_CODE_PORT_UNREACHABLE = 3;
    public static final int ICMP_CODE_HOST_UNREACHABLE = 1;
    public static final int ICMP_CODE_NET_UNREACHABLE = 0;
    
    /**
     * Represents a parsed IP header.
     */
    public static class IpHeader {
        public final int version;
        public final int headerLength;
        public final int totalLength;
        public final int ttl;
        public final int protocol;
        public final InetAddress sourceAddress;
        public final InetAddress destAddress;
        
        public IpHeader(int version, int headerLength, int totalLength, int ttl,
                        int protocol, InetAddress sourceAddress, InetAddress destAddress) {
            this.version = version;
            this.headerLength = headerLength;
            this.totalLength = totalLength;
            this.ttl = ttl;
            this.protocol = protocol;
            this.sourceAddress = sourceAddress;
            this.destAddress = destAddress;
        }
    }
    
    /**
     * Represents a parsed ICMP header.
     */
    public static class IcmpHeader {
        public final int type;
        public final int code;
        public final int checksum;
        public final byte[] payload;
        public final IpHeader originalIpHeader;  // For Time Exceeded / Dest Unreachable
        
        public IcmpHeader(int type, int code, int checksum, byte[] payload, 
                          IpHeader originalIpHeader) {
            this.type = type;
            this.code = code;
            this.checksum = checksum;
            this.payload = payload;
            this.originalIpHeader = originalIpHeader;
        }
        
        public boolean isTimeExceeded() {
            return type == ICMP_TIME_EXCEEDED;
        }
        
        public boolean isDestinationUnreachable() {
            return type == ICMP_DEST_UNREACHABLE;
        }
        
        public boolean isEchoReply() {
            return type == ICMP_ECHO_REPLY;
        }
        
        public boolean isPortUnreachable() {
            return type == ICMP_DEST_UNREACHABLE && code == ICMP_CODE_PORT_UNREACHABLE;
        }
    }
    
    /**
     * Parses an IP header from raw bytes.
     * 
     * @param data Raw packet data starting with IP header
     * @return Parsed IpHeader or null if invalid
     */
    public static IpHeader parseIpHeader(byte[] data) {
        if (data == null || data.length < IP_HEADER_MIN_LEN) {
            return null;
        }
        
        try {
            int versionIhl = data[IP_VERSION_IHL] & 0xFF;
            int version = (versionIhl >> 4) & 0x0F;
            int headerLength = (versionIhl & 0x0F) * 4;  // In bytes
            
            if (version != 4) {
                return null;  // Only IPv4 supported
            }
            
            int totalLength = ((data[IP_TOTAL_LENGTH] & 0xFF) << 8) | 
                              (data[IP_TOTAL_LENGTH + 1] & 0xFF);
            int ttl = data[IP_TTL] & 0xFF;
            int protocol = data[IP_PROTOCOL] & 0xFF;
            
            byte[] srcAddr = new byte[4];
            byte[] dstAddr = new byte[4];
            System.arraycopy(data, IP_SRC_ADDR, srcAddr, 0, 4);
            System.arraycopy(data, IP_DST_ADDR, dstAddr, 0, 4);
            
            InetAddress sourceAddress = InetAddress.getByAddress(srcAddr);
            InetAddress destAddress = InetAddress.getByAddress(dstAddr);
            
            return new IpHeader(version, headerLength, totalLength, ttl, 
                               protocol, sourceAddress, destAddress);
        } catch (UnknownHostException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }
    
    /**
     * Parses an ICMP header from raw bytes (after IP header).
     * 
     * @param data Raw packet data (IP header + ICMP)
     * @return Parsed IcmpHeader or null if invalid
     */
    public static IcmpHeader parseIcmpHeader(byte[] data) {
        IpHeader ipHeader = parseIpHeader(data);
        if (ipHeader == null) {
            return null;
        }
        
        return parseIcmpHeader(data, ipHeader.headerLength);
    }
    
    /**
     * Parses an ICMP header starting at the given offset.
     * 
     * @param data Raw packet data
     * @param offset Offset to start of ICMP header
     * @return Parsed IcmpHeader or null if invalid
     */
    public static IcmpHeader parseIcmpHeader(byte[] data, int offset) {
        if (data == null || data.length < offset + ICMP_HEADER_LEN) {
            return null;
        }
        
        try {
            int type = data[offset + ICMP_TYPE] & 0xFF;
            int code = data[offset + ICMP_CODE] & 0xFF;
            int checksum = ((data[offset + ICMP_CHECKSUM] & 0xFF) << 8) | 
                          (data[offset + ICMP_CHECKSUM + 1] & 0xFF);
            
            // Extract payload
            int payloadLen = data.length - offset - ICMP_HEADER_LEN;
            byte[] payload = null;
            if (payloadLen > 0) {
                payload = new byte[payloadLen];
                System.arraycopy(data, offset + ICMP_HEADER_LEN, payload, 0, payloadLen);
            }
            
            // For Time Exceeded and Destination Unreachable, parse original IP header
            IpHeader originalIpHeader = null;
            if ((type == ICMP_TIME_EXCEEDED || type == ICMP_DEST_UNREACHABLE) && 
                payload != null && payload.length >= IP_HEADER_MIN_LEN) {
                originalIpHeader = parseIpHeader(payload);
            }
            
            return new IcmpHeader(type, code, checksum, payload, originalIpHeader);
        } catch (ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }
    
    /**
     * Extracts the source IP address from an IP packet.
     * 
     * @param data Raw packet data
     * @return Source InetAddress or null if invalid
     */
    public static InetAddress extractSourceAddress(byte[] data) {
        if (data == null || data.length < IP_SRC_ADDR + 4) {
            return null;
        }
        
        try {
            byte[] addr = new byte[4];
            System.arraycopy(data, IP_SRC_ADDR, addr, 0, 4);
            return InetAddress.getByAddress(addr);
        } catch (UnknownHostException e) {
            return null;
        }
    }
    
    /**
     * Extracts the destination IP address from an IP packet.
     * 
     * @param data Raw packet data
     * @return Destination InetAddress or null if invalid
     */
    public static InetAddress extractDestAddress(byte[] data) {
        if (data == null || data.length < IP_DST_ADDR + 4) {
            return null;
        }
        
        try {
            byte[] addr = new byte[4];
            System.arraycopy(data, IP_DST_ADDR, addr, 0, 4);
            return InetAddress.getByAddress(addr);
        } catch (UnknownHostException e) {
            return null;
        }
    }
    
    /**
     * Gets the IP header length from a packet.
     * 
     * @param data Raw packet data
     * @return Header length in bytes, or -1 if invalid
     */
    public static int getIpHeaderLength(byte[] data) {
        if (data == null || data.length < 1) {
            return -1;
        }
        int ihl = data[IP_VERSION_IHL] & 0x0F;
        return ihl * 4;
    }
    
    /**
     * Gets the protocol number from an IP packet.
     * 
     * @param data Raw packet data
     * @return Protocol number, or -1 if invalid
     */
    public static int getProtocol(byte[] data) {
        if (data == null || data.length <= IP_PROTOCOL) {
            return -1;
        }
        return data[IP_PROTOCOL] & 0xFF;
    }
    
    /**
     * Verifies the ICMP checksum.
     * 
     * @param data Raw packet data (IP + ICMP)
     * @return true if checksum is valid
     */
    public static boolean verifyIcmpChecksum(byte[] data) {
        IpHeader ipHeader = parseIpHeader(data);
        if (ipHeader == null) {
            return false;
        }
        
        int icmpOffset = ipHeader.headerLength;
        int icmpLength = data.length - icmpOffset;
        
        if (icmpLength < ICMP_HEADER_LEN) {
            return false;
        }
        
        byte[] icmpData = new byte[icmpLength];
        System.arraycopy(data, icmpOffset, icmpData, 0, icmpLength);
        
        return Checksum.verify(icmpData);
    }
    
    /**
     * Extracts the original destination port from a Time Exceeded or Dest Unreachable response.
     * The original UDP header is embedded in the ICMP payload.
     * 
     * @param data Raw packet data (IP + ICMP)
     * @return Original destination port, or -1 if not found
     */
    public static int extractOriginalDestPort(byte[] data) {
        IcmpHeader icmp = parseIcmpHeader(data);
        if (icmp == null || icmp.originalIpHeader == null) {
            return -1;
        }
        
        // Original IP header starts at ICMP payload offset
        int ipHeaderLen = icmp.originalIpHeader.headerLength;
        
        // UDP header starts after IP header in the payload
        int udpHeaderOffset = ipHeaderLen;
        if (icmp.payload == null || icmp.payload.length < udpHeaderOffset + 4) {
            return -1;
        }
        
        // Destination port is bytes 2-3 of UDP header
        int destPort = ((icmp.payload[udpHeaderOffset + 2] & 0xFF) << 8) |
                       (icmp.payload[udpHeaderOffset + 3] & 0xFF);
        
        return destPort;
    }
}
