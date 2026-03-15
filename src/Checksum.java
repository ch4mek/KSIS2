/**
 * Utility class for calculating Internet checksum as defined in RFC 1071.
 * 
 * The Internet checksum is used in IP, ICMP, TCP, and UDP protocols.
 * Algorithm:
 * 1. Sum all 16-bit words in the data
 * 2. Add any carry bits back into the sum
 * 3. Take one's complement of the result
 */
public class Checksum {
    
    /**
     * Calculates the Internet checksum for the given data.
     * 
     * @param data The byte array to calculate checksum over
     * @return The 16-bit checksum value
     */
    public static short calculate(byte[] data) {
        if (data == null || data.length == 0) {
            return 0;
        }
        
        long sum = 0;
        
        // Sum all 16-bit words (big-endian)
        for (int i = 0; i < data.length - 1; i += 2) {
            int word = ((data[i] & 0xFF) << 8) | (data[i + 1] & 0xFF);
            sum += word;
        }
        
        // Handle odd-length case - pad with zero byte
        if ((data.length & 1) != 0) {
            sum += (data[data.length - 1] & 0xFF) << 8;
        }
        
        // Fold 32-bit sum into 16 bits (add carry bits)
        while ((sum >> 16) != 0) {
            sum = (sum & 0xFFFF) + (sum >> 16);
        }
        
        // One's complement
        return (short) (~sum & 0xFFFF);
    }
    
    /**
     * Verifies the checksum of a data block.
     * 
     * @param data The data including the checksum field
     * @return true if checksum is valid, false otherwise
     */
    public static boolean verify(byte[] data) {
        return calculate(data) == 0;
    }
    
    /**
     * Calculates checksum for ICMP packet with pseudo-header.
     * 
     * @param srcIp Source IP address bytes
     * @param dstIp Destination IP address bytes
     * @param protocol Protocol number (1 for ICMP)
     * @param icmpData ICMP header and data
     * @return The 16-bit checksum value
     */
    public static short calculateWithPseudoHeader(byte[] srcIp, byte[] dstIp, 
                                                   int protocol, byte[] icmpData) {
        int totalLength = 12 + icmpData.length; // 12 = pseudo-header size
        byte[] buffer = new byte[totalLength];
        
        // Build pseudo-header
        // Source IP (4 bytes)
        System.arraycopy(srcIp, 0, buffer, 0, 4);
        // Destination IP (4 bytes)
        System.arraycopy(dstIp, 0, buffer, 4, 4);
        // Zero (1 byte) + Protocol (1 byte)
        buffer[8] = 0;
        buffer[9] = (byte) protocol;
        // Length (2 bytes, big-endian)
        buffer[10] = (byte) ((icmpData.length >> 8) & 0xFF);
        buffer[11] = (byte) (icmpData.length & 0xFF);
        // ICMP data
        System.arraycopy(icmpData, 0, buffer, 12, icmpData.length);
        
        return calculate(buffer);
    }
}
