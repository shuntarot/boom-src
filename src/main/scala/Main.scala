package boomsrc

import circt.stage.ChiselStage

object Emit {
  /** Plain Verilog for Vivado and Verilator: no randomization preambles, no
    * source locators, and no SystemVerilog constructs that older tools trip
    * on. printf and assert stay, under `ifndef SYNTHESIS`.
    */
  def apply(gen: => chisel3.RawModule, args: Array[String]): Unit = {
    ChiselStage.emitSystemVerilogFile(
      gen,
      args,
      Array(
        "-disable-all-randomization",
        "-strip-debug-info",
        "--lowering-options=disallowLocalVariables,disallowPackedArrays," +
          "noAlwaysComb,emittedLineLength=200,locationInfoStyle=none"))
  }
}

object V3W2Main extends App {
  implicit val p: org.chipsalliance.cde.config.Parameters = new BoomV3W2Config()
  Emit(new BoomTop(), args)
}

object V3W4Main extends App {
  implicit val p: org.chipsalliance.cde.config.Parameters = new BoomV3W4Config()
  Emit(new BoomTop(), args)
}
