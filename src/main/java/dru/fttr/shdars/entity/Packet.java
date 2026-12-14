package dru.fttr.shdars.entity;

/**
 * 微秒级连续时间戳 MPDU 数据包实体。
 */
public record Packet(long id, int staId, int sfuId, AccessCategory ac, long generatedUs, int bits) {
    public Packet(long id, int staId, int sfuId, AccessCategory ac, long generatedUs) {
        this(id, staId, sfuId, ac, generatedUs, ac.bits);
    }

    public Packet {
        if (bits <= 0) throw new IllegalArgumentException("empty payload");
    }

    public long deadlineUs() {
        return generatedUs + ac.deadlineUs;
    }
}
