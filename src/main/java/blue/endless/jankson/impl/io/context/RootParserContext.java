/*
 * MIT License
 *
 * Copyright (c) 2018-2025 Falkreon (Isaac Ellingson)
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package blue.endless.jankson.impl.io.context;

import java.io.IOException;
import java.util.function.Consumer;

import blue.endless.jankson.api.SyntaxError;
import blue.endless.jankson.api.io.StructuredData;
import blue.endless.jankson.api.io.json.JsonReaderOptions;
import blue.endless.jankson.impl.io.LookaheadCodePointReader;

public class RootParserContext implements ParserContext {
	
	private final JsonReaderOptions options;
	private boolean complete = false;
	private Boolean bareRootObject;
	
	private String bufferedKey = null;
	
	public RootParserContext(JsonReaderOptions options) {
		this.options = options;
		this.bareRootObject = options.isBareRootObject() ? null : Boolean.FALSE;
	}
	
	@Override
	public void parse(LookaheadCodePointReader reader, Consumer<StructuredData> elementConsumer, Consumer<ParserContext> pusher) throws IOException, SyntaxError {
		emitComments(reader, elementConsumer);
		
		int ch = reader.peek();
		switch (ch) {
			case -1 -> {
				complete = true;
				if (bufferedKey != null) {
					// We buffered a String we found, but it seems to be the whole object value.
					elementConsumer.accept(StructuredData.primitive(bufferedKey));
					bufferedKey = null;
				}
				if (bareRootObject == Boolean.TRUE) {
					// We must close the object if we are a bare root object
					elementConsumer.accept(StructuredData.OBJECT_END);
				}
				elementConsumer.accept(StructuredData.EOF);
			}
			case '{' -> {
				pusher.accept(new ObjectParserContext(options));
				if (bareRootObject == null) bareRootObject = Boolean.FALSE;
			}
			case '[' -> {
				pusher.accept(new ArrayParserContext(options));
				if (bareRootObject == null) bareRootObject = Boolean.FALSE;
			}
			default -> {
				if (ch == options.getKeyValueSeparator() && bareRootObject != Boolean.FALSE) {
					if (bareRootObject == null) {
						pusher.accept(new ObjectParserContext(options));
						elementConsumer.accept(StructuredData.OBJECT_START);
						bareRootObject = Boolean.TRUE;
					}
					elementConsumer.accept(StructuredData.objectKey(bufferedKey));
					bufferedKey = null;
					reader.read();
					// Next thing will be a Value, but it'll be caught by the next parse call.
					break;
				}
				
				if (NumberValueParser.canReadStatic(reader)) {
					Number value = NumberValueParser.readStatic(reader);
					elementConsumer.accept(StructuredData.primitive(value));
				} else if (BooleanValueParser.canReadStatic(reader)) {
					Boolean value = BooleanValueParser.readStatic(reader);
					elementConsumer.accept(StructuredData.primitive(value));
				} else if (checkForNullLiteral(reader)) {
					reader.readString(4); //Consume the null literal
					elementConsumer.accept(StructuredData.NULL);
				} else if (StringValueParser.canReadStatic(reader)) {
					String s = StringValueParser.readStatic(reader);
					if (options.isBareRootObject()) {
						// This could be either a key of a bare root object, or it could be a primitive String root object.
						// Buffer it for now - if we find a colon later, it's a key.
						bufferedKey = s;
					} else {
						elementConsumer.accept(StructuredData.primitive(s));
					}
				} else {
					if (bareRootObject != Boolean.FALSE && options.isUnquotedKeys()) {
						// If we get here, we might just have received a root key!
						// So we should try to parse it before failing the parse.
						int readLen = 1;
						int keyCodepoint;
						while ((keyCodepoint = reader.peek(readLen)) != -1 &&
								keyCodepoint != options.getKeyValueSeparator() &&
								keyCodepoint != '\r' && keyCodepoint != '\n' &&
								keyCodepoint != '{' && keyCodepoint != '[') {
							readLen++;
						}
						if (keyCodepoint != -1 && keyCodepoint != '\r' && keyCodepoint != '\n') {
							if (bareRootObject == null) {
								pusher.accept(new ObjectParserContext(options));
								elementConsumer.accept(StructuredData.OBJECT_START);
								bareRootObject = Boolean.TRUE;
							}
							String rawObjectKey = reader.readString(readLen - 1);
							String objectKey = rawObjectKey.stripTrailing();
							elementConsumer.accept(StructuredData.objectKey(objectKey));
							if (rawObjectKey.length() != objectKey.length()) {
								elementConsumer.accept(StructuredData.whitespace(
										rawObjectKey.substring(objectKey.length())));
							}
							if (keyCodepoint == options.getKeyValueSeparator()) {
								reader.read();
							}
							// Next thing will be a Value, but it'll be caught by the next parse call.
							return;
						}
					}
					throw new SyntaxError("Unable to handle root context char: '" + ch + "'");
				}
			}
		}
	}
	
	private boolean checkForNullLiteral(LookaheadCodePointReader reader) throws IOException {
		String maybeNull = reader.peekString(4);
		int extra = reader.peek(5);
		if (Character.isLetterOrDigit(extra)) return false; //some token *starts with* "null" but is not null.
		return maybeNull.equals("null");
	}
	
	@Override
	public boolean isComplete(LookaheadCodePointReader reader) {
		return complete;
	}
	
}
