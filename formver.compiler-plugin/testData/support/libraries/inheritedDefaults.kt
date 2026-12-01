package external.defaults

interface Selector {
    fun select(first: Int, last: Int = first): Int
}

interface Narrowed : Selector {
    override fun select(first: Int, last: Int): Int
}
