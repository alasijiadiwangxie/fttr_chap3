package dru.fttr.shdars.entity;

/**
 * 微秒级连续时间戳 MPDU 数据包实体。
 */
public record Packet(long id, int staId, int sfuId, AccessCategory ac, long generatedUs) {
    public int bits() {
        return ac.bits;
    }

    public long deadlineUs() {
        return generatedUs + ac.deadlineUs;
    }
}
