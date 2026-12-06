'use strict';

const { readMemory, addNote } = require('./store');

function createNote(userId, text, projectId = null) {
  return addNote(userId, text, projectId);
}

function getNotes(userId, projectId = null) {
  const memory = readMemory(userId);

  if (!projectId) {
    return memory.notes;
  }

  return memory.notes.filter(note => note.projectId === projectId);
}

function searchNotes(userId, query) {
  if (typeof query !== 'string' || !query.trim()) {
    return [];
  }

  const memory = readMemory(userId);
  const search = query.trim().toLowerCase();

  return memory.notes.filter(note =>
    typeof note.text === 'string' &&
    note.text.toLowerCase().includes(search)
  );
}

module.exports = {
  createNote,
  getNotes,
  searchNotes
};
