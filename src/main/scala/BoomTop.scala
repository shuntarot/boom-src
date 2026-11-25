package boomsrc

import chisel3._
import chisel3.util._

import org.chipsalliance.cde.config._
import org.chipsalliance.diplomacy.bundlebridge._
import org.chipsalliance.diplomacy.lazymodule._

import freechips.rocketchip.amba.axi4._
import freechips.rocketchip.devices.debug._
import freechips.rocketchip.devices.tilelink._
import freechips.rocketchip.diplomacy.{AddressSet, DisableMonitors, RegionType, TransferSizes}
import freechips.rocketchip.resources.{DTSTimebase, MemoryDevice}
import freechips.rocketchip.subsystem._
import freechips.rocketchip.system.BaseConfig
import freechips.rocketchip.tilelink._
import freechips.rocketchip.util._

//============================================================
// Configs
//============================================================

/** What every BOOM here has, whatever its width: RV64GC with Sv39 and the
  * CLINT. No L2: a broadcast hub keeps the L1 coherent with memory. No PLIC
  * and no external interrupts. The debug module is reached over DMI (BoomTop
  * gives it an APB port). No TileLink monitors (they only check, in
  * simulation).
  *
  * Memory is 2 GB at 0x8000_0000 on one AXI4 port. Within it, 32 MB at
  * 0x8200_0000 is not cached, so the host and the core see the same bytes
  * there (a console in memory, tohost).
  *
  * The ports, memory map and devices are those of rocket-src's LinuxRocket.
  */
class BoomBaseConfig extends Config(
  new WithoutTLMonitors ++
  new WithMemPort(0x0080000000L, 0x0080000000L) ++
  new WithUncachedWindow(0x0082000000L, 0x0002000000L) ++
  new WithNoMMIOPort ++
  new WithNoSlavePort ++
  new WithNoPLIC ++
  new WithRTCDivider(10) ++
  new WithBootROMNoResetVector ++
  new WithCoherentBusTopology ++
  new BaseConfig
)

/** BOOM v3, decode width 2 (BOOM's MediumBoom): fetch 4, ROB 64, TAGE-L,
  * 16 KB L1 I and D caches (4 ways), a non-blocking data cache (2 MSHRs).
  */
class BoomV3W2Config extends Config(
  new boom.v3.common.WithNMediumBooms(1) ++
  new BoomBaseConfig
)

/** BOOM v3, decode width 4 (BOOM's MegaBoom), as BOOM sets it: fetch 8,
  * ROB 128, TAGE-L, 32 KB L1 I and D caches (8 ways), a non-blocking data
  * cache (8 MSHRs) with next-line prefetching.
  */
class BoomV3W4Config extends Config(
  new boom.v3.common.WithNMegaBooms(1) ++
  new BoomBaseConfig
)

class WithMemPort(b: BigInt, n: BigInt) extends Config((site, here, up) => {
  case ExtMem => up(ExtMem, site).map(
    x => x.copy(master = x.master.copy(base = b, size = n, idBits = 6)))
})

/** Part of memory that the core does not cache. */
case class UncachedWindow(base: BigInt, size: BigInt)
case object UncachedWindowKey extends Field[Option[UncachedWindow]](None)

class WithUncachedWindow(b: BigInt, n: BigInt) extends Config((site, here, up) => {
  case UncachedWindowKey => Some(UncachedWindow(b, n))
})

// The CLINT stays. No PLIC and no external interrupts.
class WithNoPLIC extends Config((site, here, up) => {
  case NExtTopInterrupts => 0
  case PLICKey => None
})

/** mtime counts at 1/n of the core clock, whatever the clock is. The RTC
  * divides the frequency of the bus the CLINT is on by the timebase; both
  * are nominal here (the device tree for Linux is written by hand, for the
  * real clock). All buses run on the core clock.
  */
class WithRTCDivider(n: Int) extends Config((site, here, up) => {
  case ControlBusKey => up(ControlBusKey, site).copy(dtsFrequency = Some(BigInt(n) * 1000000))
  case PeripheryBusKey => up(PeripheryBusKey, site).copy(dtsFrequency = Some(BigInt(n) * 1000000))
  case DTSTimebase => BigInt(1000000)
})

/** The boot ROM stays at 0x1_0000, but the top drives the reset vector
  * (boot_mode below).
  */
class WithBootROMNoResetVector extends Config((site, here, up) => {
  case BootROMLocated(InSubsystem) => up(BootROMLocated(InSubsystem), site)
    .map(_.copy(driveResetVector = false))
})

//============================================================
// Memory port with an uncached window
//============================================================

/** CanHaveMasterAXI4MemPort, one channel, no incoherent alias, and with the
  * window of UncachedWindowKey taken out of the cached memory. The window is
  * VOLATILE: the broadcast hub only tracks UNCACHED regions, so the core does
  * not cache it, and the host may change it.
  */
trait CanHaveWindowedMemPort { this: BaseSubsystem =>
  private val memParams = p(ExtMem).get.master
  private val window = p(UncachedWindowKey).get
  private val idBits = memParams.idBits
  private val device = new MemoryDevice
  private val mbus = tlBusWrapperLocationMap.get(MBUS).getOrElse(viewpointBus)

  require(window.base >= memParams.base &&
    window.base + window.size <= memParams.base + memParams.size)

  private val windowSets = AddressSet.misaligned(window.base, window.size)
  private val cachedSets =
    AddressSet.misaligned(memParams.base, window.base - memParams.base) ++
    AddressSet.misaligned(window.base + window.size,
      memParams.base + memParams.size - (window.base + window.size))

  val memAXI4Node = AXI4SlaveNode(Seq(AXI4SlavePortParameters(
    slaves = Seq(
      AXI4SlaveParameters(
        address       = cachedSets,
        resources     = device.reg,
        regionType    = RegionType.UNCACHED, // cacheable
        executable    = true,
        supportsWrite = TransferSizes(1, mbus.blockBytes),
        supportsRead  = TransferSizes(1, mbus.blockBytes),
        interleavedId = Some(0)),
      AXI4SlaveParameters(
        address       = windowSets,
        regionType    = RegionType.VOLATILE, // not cached
        executable    = false,
        supportsWrite = TransferSizes(1, mbus.blockBytes),
        supportsRead  = TransferSizes(1, mbus.blockBytes),
        interleavedId = Some(0))),
    beatBytes = memParams.beatBytes)))

  mbus.coupleTo("memory_controller_port_named_axi4") {
    (DisableMonitors { implicit p => memAXI4Node := AXI4UserYanker() }
      := AXI4IdIndexer(idBits)
      := TLToAXI4()
      := TLWidthWidget(mbus.beatBytes)
      := _
    )
  }

  val mem_axi4 = InModuleBody { memAXI4Node.makeIOs() }
}

//============================================================
// Subsystem
//============================================================

/** RocketSubsystem without the Rocket-specific parts, with the boot ROM and
  * the memory port.
  *
  * Without a PLIC, rocket-chip puts the registers that carry meip and seip
  * to the tiles in the subsystem itself, which has no clock. They go in a
  * domain on the sbus clock instead.
  */
class BoomSubsystem(implicit p: Parameters) extends BaseSubsystem
    with InstantiatesHierarchicalElements
    with HasTileNotificationSinks
    with HasTileInputConstants
    with CanHavePeripheryCLINT
    with CanHavePeripheryPLIC
    with HasPeripheryDebug
    with HasHierarchicalElementsRootContext
    with HasHierarchicalElements
    with CanHaveWindowedMemPort
{
  lazy val extIntDomain = locateTLBusWrapper(SBUS).generateSynchronousDomain("ext_int")
  override def meipDomain = plicDomainOpt.getOrElse(extIntDomain)
  override def seipDomain = plicDomainOpt.getOrElse(extIntDomain)

  val bootROM = p(BootROMLocated(location)).map { BootROM.attach(_, this, CBUS) }

  val resetVectorSource = BundleBridgeSource[UInt]()
  tileResetVectorNexusNode := resetVectorSource

  override lazy val module = new BoomSubsystemModuleImp(this)
}

class BoomSubsystemModuleImp[+L <: BoomSubsystem](_outer: L) extends BaseSubsystemModuleImp(_outer)
    with HasHierarchicalElementsRootContextModuleImp
    with HasRTCModuleImp
    with DontTouch
{
  override lazy val outer = _outer

  // boot_mode 0: jump to DRAM, 1: wait for debugger in the boot ROM loop
  val boot_mode = IO(Input(Bool()))
  outer.resetVectorSource.bundle := Mux(boot_mode, 0x10040.U, 0x10000.U)
}

//============================================================
// APB to DMI
//============================================================

/** An APB slave in front of the debug module's DMI: DMI register n is at
  * byte address n * 4. One transfer at a time; pready rises when the DMI
  * answers. Addresses wrap at the DMI's address width.
  *
  * rocket-chip can export the debug module on APB itself, but that path
  * does not elaborate with Chisel 6, so the top does it with DMI.
  */
class APBToDMI(addrBits: Int) extends Module {
  val io = IO(new Bundle {
    val psel    = Input(Bool())
    val penable = Input(Bool())
    val pwrite  = Input(Bool())
    val paddr   = Input(UInt(12.W))
    val pwdata  = Input(UInt(32.W))
    val prdata  = Output(UInt(32.W))
    val pready  = Output(Bool())
    val req     = Decoupled(new DMIReq(addrBits))
    val resp    = Flipped(Decoupled(new DMIResp))
  })

  val sIdle :: sReq :: sResp :: sDone :: Nil = Enum(4)
  val state = RegInit(sIdle)
  val rdata = Reg(UInt(32.W))

  io.req.valid     := state === sReq
  io.req.bits.addr := io.paddr(addrBits + 1, 2)
  io.req.bits.data := io.pwdata
  io.req.bits.op   := Mux(io.pwrite, DMIConsts.dmi_OP_WRITE, DMIConsts.dmi_OP_READ)
  io.resp.ready    := state === sResp
  io.prdata        := rdata
  io.pready        := state === sDone

  switch (state) {
    is (sIdle) { when (io.psel && io.penable) { state := sReq } }
    is (sReq)  { when (io.req.fire) { state := sResp } }
    is (sResp) { when (io.resp.fire) { rdata := io.resp.bits.data; state := sDone } }
    is (sDone) { state := sIdle }
  }
}

//============================================================
// Top for FPGA
//============================================================

/** BoomSubsystem as a top-level module with one clock and reset, and the
  * same ports as rocket-src's LinuxRocket.
  *
  * The debug module is on APB: its DMI register n is at byte address n * 4,
  * on 12 address bits, and it runs on debug_apb_clock and debug_apb_reset.
  */
class BoomTop(implicit p: Parameters) extends Module {
  val ldut = LazyModule(new BoomSubsystem)
  val dut = Module(ldut.module)

  ldut.io_clocks.get.elements.values.foreach { c =>
    c.clock := clock
    c.reset := reset
  }

  val mem_axi4 = IO(chiselTypeOf(ldut.mem_axi4.getWrappedValue))
  mem_axi4 <> ldut.mem_axi4.getWrappedValue

  val rc = ldut.resetctrl.getWrappedValue.get
  val resetctrl = IO(chiselTypeOf(rc))
  rc <> resetctrl

  val debug = ldut.debug.getWrappedValue.get
  val debug_clock = IO(Input(Clock()))
  val debug_reset = IO(Input(Bool()))
  val debug_ndreset = IO(Output(Bool()))
  val debug_dmactive = IO(Output(Bool()))
  val debug_dmactiveAck = IO(Input(Bool()))
  debug.clock := debug_clock
  debug.reset := debug_reset
  debug_ndreset := debug.ndreset
  debug_dmactive := debug.dmactive
  debug.dmactiveAck := debug_dmactiveAck

  val debug_apb_clock = IO(Input(Clock()))
  val debug_apb_reset = IO(Input(Bool()))
  val debug_apb_psel = IO(Input(Bool()))
  val debug_apb_penable = IO(Input(Bool()))
  val debug_apb_pwrite = IO(Input(Bool()))
  val debug_apb_paddr = IO(Input(UInt(12.W)))
  val debug_apb_pwdata = IO(Input(UInt(32.W)))
  val debug_apb_prdata = IO(Output(UInt(32.W)))
  val debug_apb_pready = IO(Output(Bool()))

  val dmi = debug.clockeddmi.get
  dmi.dmiClock := debug_apb_clock
  dmi.dmiReset := debug_apb_reset
  val apb2dmi = withClockAndReset(debug_apb_clock, debug_apb_reset) {
    Module(new APBToDMI(dmi.dmi.req.bits.addr.getWidth))
  }
  apb2dmi.io.psel := debug_apb_psel
  apb2dmi.io.penable := debug_apb_penable
  apb2dmi.io.pwrite := debug_apb_pwrite
  apb2dmi.io.paddr := debug_apb_paddr
  apb2dmi.io.pwdata := debug_apb_pwdata
  debug_apb_prdata := apb2dmi.io.prdata
  debug_apb_pready := apb2dmi.io.pready
  dmi.dmi.req <> apb2dmi.io.req
  apb2dmi.io.resp <> dmi.dmi.resp

  // No external interrupts: meip and seip are tied to 0.
  dut.meip.foreach(_.foreach(_ := false.B))
  dut.seip.foreach(_.foreach(_ := false.B))
  val boot_mode = IO(Input(Bool()))
  dut.boot_mode := boot_mode
}
