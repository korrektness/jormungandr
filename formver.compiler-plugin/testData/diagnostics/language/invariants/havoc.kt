// FULL_VIPER_DUMP


<!VIPER_TEXT!>class B<!>()

// VACUOUS: A con ENTRY
// VACUOUS: A con EXIT
<!VIPER_TEXT!>class A<!>(
    var unit: Unit,
    var nothing: Nothing,
    var any: Any,
    var int: Int,
    var boolean: Boolean,
    var char: Char,
    var string: String,
    var classType: B,
    var unitNull: Unit?,
    var nothingNull: Nothing?,
    var anyNull: Any?,
    var intNull: Int?,
    var booleanNull: Boolean?,
    var charNull: Char?,
    var stringNull: String?,
    var classTypeNull: B?,
)

fun <!VIPER_TEXT!>havoc<!>(a: A): Unit {
    var localUnit = a.unit
    var localAny = a.any
    var localInt = a.int
    var localBoolean = a.boolean
    var localChar = a.char
    var localString = a.string
    var localClassType = a.classType
    var localUnitNull = a.unitNull
    var localNothingNull = a.nothingNull
    var localAnyNull = a.anyNull
    var localIntNull = a.intNull
    var localBooleanNull = a.booleanNull
    var localCharNull = a.charNull
    var localStringNull = a.stringNull
    var localClassTypeNull = a.classTypeNull
}

// No value has type Nothing, so the read ends every path through this function.
// VACUOUS: havocNothing havocNothing EXIT
fun <!VIPER_TEXT!>havocNothing<!>(a: A): Unit {
    var localNothing = a.nothing
}
