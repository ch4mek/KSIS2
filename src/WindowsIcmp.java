import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import com.sun.jna.ptr.PointerByReference;

/**
 * Windows ICMP API wrapper using JNA.
 * Uses Windows Icmp.dll for proper ICMP Echo with TTL support.
 * This allows receiving ICMP Time Exceeded messages from intermediate routers.
 * 
 * If JNA is not available, returns false from initialize().
 */
public class WindowsIcmp {
    
    // ICMP message types
    public static final int ICMP_ECHO_REPLY = 0;
    public static final int ICMP_DEST_UNREACHABLE = 3;
    public static final int ICMP_TIME_EXCEEDED = 11;
    
    // IP status codes
    public static final int IP_SUCCESS = 0;
    public static final int IP_REQ_TIMED_OUT = 11010;
    public static final int IP_TTL_EXPIRED_TRANSIT = 11013;
    public static final int IP_DEST_NET_UNREACHABLE = 11002;
    public static final int IP_DEST_HOST_UNREACHABLE = 11003;
    
    /**
     * JNA interface for Windows ICMP library (iphlpapi.dll).
     */
    public interface Iphlpapi extends Library {
        /**
         * Opens an ICMP handle.
         * @return Handle for ICMP operations, or INVALID_HANDLE_VALUE on failure
         */
        Pointer IcmpCreateFile();
        
        /**
         * Closes an ICMP handle.
         * @param handle The ICMP handle to close
         * @return TRUE if successful, FALSE otherwise
         */
        boolean IcmpCloseHandle(Pointer handle);
        
        /**
         * Sends an ICMP Echo request.
         * 
         * @param handle ICMP handle from IcmpCreateFile
         * @param destinationAddress Destination IP address in network byte order
         * @param requestData Data to send in the request
         * @param requestSize Size of request data
         * @param requestOptions IP options (TTL is set here)
         * @param replyBuffer Buffer to receive the reply
         * @param replySize Size of reply buffer
         * @param timeoutMs Timeout in milliseconds
         * @param replyOverlapped Reserved, must be NULL
         * @return Number of replies received, or 0 on error
         */
        int IcmpSendEcho(Pointer handle, int destinationAddress,
                         byte[] requestData, short requestSize,
                         IP_OPTION_INFORMATION requestOptions,
                         Pointer replyBuffer, int replySize,
                         int timeoutMs, Pointer replyOverlapped);
        
        /**
         * Sends an ICMP Echo request with extended options (Windows XP+).
         * This version allows specifying source address.
         */
        int IcmpSendEcho2(Pointer handle, int destinationAddress,
                          int sourceAddress, byte[] requestData, short requestSize,
                          IP_OPTION_INFORMATION requestOptions,
                          Pointer replyBuffer, int replySize,
                          int timeoutMs, Pointer replyOverlapped,
                          Pointer aioContext);
    }
    
    /**
     * IP options structure for ICMP requests.
     */
    @Structure.FieldOrder({"ttl", "tos", "flags", "optionsSize", "optionsData"})
    public static class IP_OPTION_INFORMATION extends Structure {
        public byte ttl;        // Time to Live
        public byte tos;        // Type of Service
        public byte flags;      // IP header flags
        public byte optionsSize; // Size of options data
        public Pointer optionsData; // Pointer to options data
        
        public IP_OPTION_INFORMATION() {
            super();
        }
        
        public IP_OPTION_INFORMATION(int ttl) {
            this.ttl = (byte) ttl;
            this.tos = 0;
            this.flags = 0;
            this.optionsSize = 0;
            this.optionsData = null;
        }
    }
    
    /**
     * ICMP Echo reply structure.
     */
    @Structure.FieldOrder({"address", "status", "roundTripTime", 
                           "dataSize", "reserved", "dataPointer", 
                           "ttl", "tos", "flags", "optionsSize", "optionsData"})
    public static class ICMP_ECHO_REPLY extends Structure {
        public int address;         // Replying address in network byte order
        public int status;          // IP status code
        public int roundTripTime;   // RTT in milliseconds
        public short dataSize;      // Size of reply data
        public short reserved;      // Reserved
        public Pointer dataPointer; // Pointer to reply data
        public byte ttl;            // TTL from reply
        public byte tos;            // TOS from reply
        public byte flags;          // IP flags from reply
        public byte optionsSize;    // Size of options data
        public Pointer optionsData; // Pointer to options data
        
        public ICMP_ECHO_REPLY() {
            super();
        }
        
        public ICMP_ECHO_REPLY(Pointer p) {
            super(p);
        }
    }
    
    /**
     * Result of an ICMP Echo request.
     */
    public static class IcmpResult {
        public final boolean success;
        public final InetAddress responder;
        public final int statusCode;
        public final int rttMillis;
        public final int ttl;
        public final byte[] data;
        
        public IcmpResult(boolean success, InetAddress responder, int statusCode, 
                         int rttMillis, int ttl, byte[] data) {
            this.success = success;
            this.responder = responder;
            this.statusCode = statusCode;
            this.rttMillis = rttMillis;
            this.ttl = ttl;
            this.data = data;
        }
        
        public boolean isDestination() {
            return statusCode == IP_SUCCESS;
        }
        
        public boolean isTimeExceeded() {
            return statusCode == IP_TTL_EXPIRED_TRANSIT;
        }
        
        public boolean isTimeout() {
            return statusCode == IP_REQ_TIMED_OUT;
        }
        
        public int getIcmpType() {
            if (statusCode == IP_SUCCESS) return ICMP_ECHO_REPLY;
            if (statusCode == IP_TTL_EXPIRED_TRANSIT) return ICMP_TIME_EXCEEDED;
            if (statusCode == IP_DEST_HOST_UNREACHABLE || 
                statusCode == IP_DEST_NET_UNREACHABLE) return ICMP_DEST_UNREACHABLE;
            return -1;
        }
    }
    
    private Iphlpapi iphlpapi;
    private Pointer icmpHandle;
    private boolean initialized = false;
    
    /**
     * Initializes the Windows ICMP API.
     * @return true if initialization succeeded
     */
    public boolean initialize() {
        if (!isJnaAvailable()) {
            System.out.println("[Debug] JNA not available");
            return false;
        }
        
        try {
            // Load the Windows ICMP library (iphlpapi.dll)
            iphlpapi = Native.load("iphlpapi", Iphlpapi.class);
            
            // Create ICMP handle
            icmpHandle = iphlpapi.IcmpCreateFile();
            
            if (icmpHandle == null || icmpHandle.equals(Pointer.NULL)) {
                System.out.println("[Debug] Failed to create ICMP handle");
                initialized = false;
                return false;
            }
            
            initialized = true;
            System.out.println("[Debug] Windows ICMP API initialized successfully");
            return true;
            
        } catch (UnsatisfiedLinkError e) {
            System.out.println("[Debug] Failed to load iphlpapi.dll: " + e.getMessage());
            initialized = false;
            return false;
        } catch (Exception e) {
            System.out.println("[Debug] Windows ICMP API initialization failed: " + e.getMessage());
            initialized = false;
            return false;
        }
    }
    
    /**
     * Closes the ICMP handle.
     */
    public void close() {
        if (icmpHandle != null && iphlpapi != null) {
            try {
                iphlpapi.IcmpCloseHandle(icmpHandle);
            } catch (Exception e) {
                // Ignore close errors
            }
            icmpHandle = null;
        }
        initialized = false;
    }
    
    /**
     * Checks if the ICMP API is initialized.
     */
    public boolean isInitialized() {
        return initialized;
    }
    
    /**
     * Sends an ICMP Echo request with the specified TTL.
     * 
     * @param destination The target address
     * @param ttl Time-to-live for this probe
     * @param timeoutMs Timeout in milliseconds
     * @param data Data to send (can be null)
     * @return IcmpResult containing the response info
     */
    public IcmpResult sendEcho(InetAddress destination, int ttl, int timeoutMs, byte[] data) {
        if (!initialized || icmpHandle == null) {
            return new IcmpResult(false, null, IP_REQ_TIMED_OUT, 0, ttl, null);
        }
        
        try {
            // Prepare request data
            byte[] requestData = data != null ? data : new byte[32];
            if (data == null) {
                // Fill with pattern data
                for (int i = 0; i < requestData.length; i++) {
                    requestData[i] = (byte) (i % 256);
                }
            }
            
            // Convert destination address to network byte order (big-endian)
            byte[] addrBytes = destination.getAddress();
            int destAddr = ((addrBytes[0] & 0xFF)) |
                          ((addrBytes[1] & 0xFF) << 8) |
                          ((addrBytes[2] & 0xFF) << 16) |
                          ((addrBytes[3] & 0xFF) << 24);
            
            // Set up IP options with TTL
            IP_OPTION_INFORMATION options = new IP_OPTION_INFORMATION(ttl);
            
            // Prepare reply buffer (must be large enough for ICMP_ECHO_REPLY + data)
            int replySize = 256 + requestData.length;
            Memory replyBuffer = new Memory(replySize);
            
            // Send ICMP Echo
            int replyCount = iphlpapi.IcmpSendEcho(
                icmpHandle,
                destAddr,
                requestData,
                (short) requestData.length,
                options,
                replyBuffer,
                replySize,
                timeoutMs,
                null
            );
            
            if (replyCount > 0) {
                // Parse the reply
                ICMP_ECHO_REPLY reply = new ICMP_ECHO_REPLY(replyBuffer);
                reply.read();
                
                // Extract responder address
                int responderAddr = reply.address;
                byte[] responderBytes = new byte[4];
                responderBytes[0] = (byte) (responderAddr & 0xFF);
                responderBytes[1] = (byte) ((responderAddr >> 8) & 0xFF);
                responderBytes[2] = (byte) ((responderAddr >> 16) & 0xFF);
                responderBytes[3] = (byte) ((responderAddr >> 24) & 0xFF);
                
                InetAddress responder = InetAddress.getByAddress(responderBytes);
                
                // Extract reply data if available
                byte[] replyData = null;
                if (reply.dataPointer != null && reply.dataSize > 0) {
                    replyData = reply.dataPointer.getByteArray(0, reply.dataSize);
                }
                
                boolean success = (reply.status == IP_SUCCESS || reply.status == IP_TTL_EXPIRED_TRANSIT);
                
                return new IcmpResult(
                    success,
                    responder,
                    reply.status,
                    reply.roundTripTime,
                    reply.ttl & 0xFF,
                    replyData
                );
            } else {
                // No reply received - timeout
                return new IcmpResult(false, null, IP_REQ_TIMED_OUT, timeoutMs, ttl, null);
            }
            
        } catch (UnknownHostException e) {
            return new IcmpResult(false, null, IP_DEST_HOST_UNREACHABLE, 0, ttl, null);
        } catch (Exception e) {
            System.out.println("[Debug] ICMP send error: " + e.getMessage());
            return new IcmpResult(false, null, IP_REQ_TIMED_OUT, 0, ttl, null);
        }
    }
    
    /**
     * Checks if JNA is available.
     */
    public static boolean isJnaAvailable() {
        try {
            Class.forName("com.sun.jna.Library");
            Class.forName("com.sun.jna.Native");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
