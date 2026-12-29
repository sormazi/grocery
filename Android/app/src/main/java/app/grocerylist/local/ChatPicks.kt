package app.grocerylist.local

/** Something to buy that was found in a list's chat. [lines] are the ids of the chat lines it came from. */
internal data class ChatPick(val name: String, val lines: List<String>)
